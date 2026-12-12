# NovaTask-API — v1.0.0

> **100% API-Driven AI Task Scheduling & Step-Wise Execution Platform (Android + FastAPI)**

NovaTask-API is a fresh, lightweight, completely API-first task scheduling app built from the ground up with **zero heavy offline models**. Every task—from natural-language planning to step-by-step execution, scheduling, and run history—flows cleanly through a pluggable REST API.

## Architecture

```
NovaTask-API/
├── backend/   # FastAPI + SQLite + Async Scheduler + Gemini / OpenAI-compatible AI Planner
└── android/   # Native Kotlin + Jetpack Compose Material 3 Android Client (NovaTaskAPI.apk)
```

## Key Features

- **100% API-Driven Lifecycle**
  - Natural-language prompt → structured, step-by-step task plan (`POST /api/tasks/plan`)
  - Full task CRUD & scheduling (`GET/POST/PUT/DELETE /api/tasks`)
  - Step-wise execution engine with live status & logs (`POST /api/tasks/{id}/run`)
  - Manual per-step status control (`POST /api/tasks/{id}/steps/{step_id}/status`)
- **Pluggable AI Providers**
  - **Gemini API** (default, `gemini-3.8-flash`)
  - **OpenAI API** or any **OpenAI-compatible custom base URL**
  - Graceful deterministic fallback parser when no API key is configured
- **Background Scheduler**
  - Supports `none`, `hourly`, `daily`, and `weekly` recurring task execution
- **Lightweight Native Android App (`com.novatask.api`)**
  - Built with Jetpack Compose & Material 3
  - Dashboard with status filters & quick AI task creation
  - Step-by-step task runner & execution log viewer
  - Settings screen for Backend URL, Auth Token, AI Provider & connection diagnostics
  - Direct Gemini API fallback mode directly from the phone when offline from the backend
  - Optional `NovaAccessibilityService` hook for device-level steps

## Quick Start — Backend

```bash
cd backend
python -m venv .venv
.venv\Scripts\activate      # Windows
pip install -r requirements.txt
copy .env.example .env      # Add your GEMINI_API_KEY (or OPENAI_API_KEY)
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

Interactive Swagger docs: `http://localhost:8000/docs`

## Quick Start — Android APK

```bash
cd android
./gradlew assembleDebug
```

Compiled APK: `android/app/build/outputs/apk/debug/NovaTaskAPI.apk`

## License

MIT
