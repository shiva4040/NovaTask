import json
import sqlite3
import uuid
from datetime import datetime, timezone
from typing import Any, Optional

from .config import config
from .models import Task, TaskCreate, TaskRun, TaskStep, TaskStepCreate, TaskUpdate


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def get_conn() -> sqlite3.Connection:
    conn = sqlite3.connect(config.db_path)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON;")
    return conn


def init_db() -> None:
    with get_conn() as conn:
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS tasks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'ready',
                schedule_at TEXT,
                repeat_rule TEXT NOT NULL DEFAULT 'none',
                source_prompt TEXT NOT NULL DEFAULT '',
                last_run_at TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS task_steps (
                id TEXT PRIMARY KEY,
                task_id TEXT NOT NULL,
                order_index INTEGER NOT NULL DEFAULT 0,
                title TEXT NOT NULL,
                action_type TEXT NOT NULL DEFAULT 'note',
                target TEXT NOT NULL DEFAULT '',
                payload_json TEXT NOT NULL DEFAULT '{}',
                status TEXT NOT NULL DEFAULT 'pending',
                output TEXT NOT NULL DEFAULT '',
                updated_at TEXT NOT NULL,
                FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS task_runs (
                id TEXT PRIMARY KEY,
                task_id TEXT NOT NULL,
                trigger TEXT NOT NULL,
                status TEXT NOT NULL,
                summary TEXT NOT NULL DEFAULT '',
                started_at TEXT NOT NULL,
                finished_at TEXT,
                FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE
            );
            """
        )


def _row_to_step(row: sqlite3.Row) -> TaskStep:
    return TaskStep(
        id=row["id"],
        task_id=row["task_id"],
        order_index=row["order_index"],
        title=row["title"],
        action_type=row["action_type"],
        target=row["target"],
        payload=json.loads(row["payload_json"] or "{}"),
        status=row["status"],
        output=row["output"],
        updated_at=row["updated_at"],
    )


def _row_to_task(conn: sqlite3.Connection, row: sqlite3.Row) -> Task:
    steps_rows = conn.execute(
        "SELECT * FROM task_steps WHERE task_id = ? ORDER BY order_index ASC, id ASC",
        (row["id"],),
    ).fetchall()
    return Task(
        id=row["id"],
        title=row["title"],
        description=row["description"],
        status=row["status"],
        schedule_at=row["schedule_at"],
        repeat_rule=row["repeat_rule"],
        source_prompt=row["source_prompt"],
        last_run_at=row["last_run_at"],
        created_at=row["created_at"],
        updated_at=row["updated_at"],
        steps=[_row_to_step(r) for r in steps_rows],
    )


def create_task(data: TaskCreate) -> Task:
    task_id = str(uuid.uuid4())
    now = utc_now()
    status = "scheduled" if data.schedule_at else "ready"
    with get_conn() as conn:
        conn.execute(
            """
            INSERT INTO tasks (id, title, description, status, schedule_at, repeat_rule, source_prompt, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                task_id,
                data.title.strip(),
                data.description.strip(),
                status,
                data.schedule_at,
                data.repeat_rule,
                data.source_prompt.strip(),
                now,
                now,
            ),
        )
        for idx, step in enumerate(data.steps):
            _insert_step(conn, task_id, step, step.order_index or idx, now)
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        return _row_to_task(conn, row)


def _insert_step(
    conn: sqlite3.Connection,
    task_id: str,
    step: TaskStepCreate,
    order_index: int,
    now: str,
) -> None:
    conn.execute(
        """
        INSERT INTO task_steps (id, task_id, order_index, title, action_type, target, payload_json, status, output, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', '', ?)
        """,
        (
            str(uuid.uuid4()),
            task_id,
            order_index,
            step.title.strip(),
            step.action_type,
            step.target.strip(),
            json.dumps(step.payload or {}),
            now,
        ),
    )


def list_tasks(status: Optional[str] = None) -> list[Task]:
    with get_conn() as conn:
        if status:
            rows = conn.execute(
                "SELECT * FROM tasks WHERE status = ? ORDER BY created_at DESC",
                (status,),
            ).fetchall()
        else:
            rows = conn.execute("SELECT * FROM tasks ORDER BY created_at DESC").fetchall()
        return [_row_to_task(conn, r) for r in rows]


def get_task(task_id: str) -> Optional[Task]:
    with get_conn() as conn:
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        return _row_to_task(conn, row) if row else None


def update_task(task_id: str, patch: TaskUpdate) -> Optional[Task]:
    with get_conn() as conn:
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        if not row:
            return None
        fields: dict[str, Any] = {}
        for key in ("title", "description", "status", "schedule_at", "repeat_rule"):
            value = getattr(patch, key)
            if value is not None:
                fields[key] = value
        fields["updated_at"] = utc_now()
        set_clause = ", ".join(f"{k} = ?" for k in fields)
        conn.execute(
            f"UPDATE tasks SET {set_clause} WHERE id = ?",
            (*fields.values(), task_id),
        )
        updated = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        return _row_to_task(conn, updated)


def delete_task(task_id: str) -> bool:
    with get_conn() as conn:
        cur = conn.execute("DELETE FROM tasks WHERE id = ?", (task_id,))
        return cur.rowcount > 0


def update_step_status(
    task_id: str, step_id: str, status: str, output: str = ""
) -> Optional[Task]:
    now = utc_now()
    with get_conn() as conn:
        cur = conn.execute(
            "UPDATE task_steps SET status = ?, output = ?, updated_at = ? WHERE id = ? AND task_id = ?",
            (status, output, now, step_id, task_id),
        )
        if cur.rowcount == 0:
            return None
        statuses = [
            r["status"]
            for r in conn.execute(
                "SELECT status FROM task_steps WHERE task_id = ?", (task_id,)
            ).fetchall()
        ]
        if statuses and all(s in ("completed", "skipped") for s in statuses):
            task_status = "completed"
        elif any(s == "failed" for s in statuses):
            task_status = "failed"
        elif any(s == "running" for s in statuses):
            task_status = "running"
        else:
            task_status = "ready"
        conn.execute(
            "UPDATE tasks SET status = ?, updated_at = ? WHERE id = ?",
            (task_status, now, task_id),
        )
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        return _row_to_task(conn, row)


def record_run(task_id: str, trigger: str, status: str, summary: str) -> TaskRun:
    run_id = str(uuid.uuid4())
    now = utc_now()
    with get_conn() as conn:
        conn.execute(
            """
            INSERT INTO task_runs (id, task_id, trigger, status, summary, started_at, finished_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (run_id, task_id, trigger, status, summary, now, now),
        )
        conn.execute(
            "UPDATE tasks SET last_run_at = ?, updated_at = ? WHERE id = ?",
            (now, now, task_id),
        )
    return TaskRun(
        id=run_id,
        task_id=task_id,
        trigger=trigger,
        status=status,
        summary=summary,
        started_at=now,
        finished_at=now,
    )


def list_runs(task_id: str) -> list[TaskRun]:
    with get_conn() as conn:
        rows = conn.execute(
            "SELECT * FROM task_runs WHERE task_id = ? ORDER BY started_at DESC LIMIT 25",
            (task_id,),
        ).fetchall()
        return [
            TaskRun(
                id=r["id"],
                task_id=r["task_id"],
                trigger=r["trigger"],
                status=r["status"],
                summary=r["summary"],
                started_at=r["started_at"],
                finished_at=r["finished_at"],
            )
            for r in rows
        ]
