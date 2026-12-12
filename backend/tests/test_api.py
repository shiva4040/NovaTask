import os
import tempfile

from fastapi.testclient import TestClient

tmp_db = os.path.join(tempfile.gettempdir(), "novatask_test.db")
if os.path.exists(tmp_db):
    os.remove(tmp_db)

os.environ["NOVATASK_DB_PATH"] = tmp_db
os.environ["NOVATASK_API_TOKEN"] = ""
os.environ["GEMINI_API_KEY"] = ""

from app.main import app  # noqa: E402


def test_health():
    with TestClient(app) as client:
        resp = client.get("/api/health")
        assert resp.status_code == 200
        data = resp.json()
        assert data["status"] == "ok"
        assert data["version"] == "1.0.0"


def test_plan_create_run_and_delete_task():
    with TestClient(app) as client:
        plan_resp = client.post(
            "/api/tasks/plan",
            json={
                "prompt": "Open Settings then wait 1 second then notify me daily",
                "create_immediately": True,
            },
        )
        assert plan_resp.status_code == 200
        plan = plan_resp.json()
        assert plan["repeat_rule"] == "daily"
        assert len(plan["steps"]) >= 3
        task_id = plan["created_task"]["id"]

        list_resp = client.get("/api/tasks")
        assert list_resp.status_code == 200
        assert any(t["id"] == task_id for t in list_resp.json())

        run_resp = client.post(f"/api/tasks/{task_id}/run")
        assert run_resp.status_code == 200
        ran = run_resp.json()
        assert ran["status"] == "completed"
        assert all(s["status"] == "completed" for s in ran["steps"])

        runs_resp = client.get(f"/api/tasks/{task_id}/runs")
        assert runs_resp.status_code == 200
        assert len(runs_resp.json()) == 1

        del_resp = client.delete(f"/api/tasks/{task_id}")
        assert del_resp.status_code == 200


def test_react_agent_step_fallback():
    with TestClient(app) as client:
        resp = client.post(
            "/api/agent/step",
            json={
                "goal": "Tap Wi-Fi settings",
                "step_number": 1,
                "max_steps": 10,
                "screen_nodes": [
                    {"text": "Wi-Fi", "desc": "Network settings", "clickable": True, "cx": 300, "cy": 420}
                ],
            },
        )
        assert resp.status_code == 200
        data = resp.json()
        assert data["action"] == "tap"
        assert data["x"] == 300
        assert data["y"] == 420
