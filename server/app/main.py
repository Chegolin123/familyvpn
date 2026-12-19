from __future__ import annotations

from pathlib import Path

from fastapi import FastAPI
from fastapi.responses import RedirectResponse
from fastapi.staticfiles import StaticFiles
from starlette.middleware.sessions import SessionMiddleware

from . import admin, api_v1, chat, db, pages
from .config import Config


def create_app(config: Config | None = None) -> FastAPI:
    cfg = config or Config.from_env()
    db.init_db(cfg)
    Path(cfg.shared_dir).mkdir(parents=True, exist_ok=True)

    app = FastAPI(title="FamilyVPN", docs_url=None, redoc_url=None, openapi_url=None)
    app.state.config = cfg
    app.add_middleware(
        SessionMiddleware,
        secret_key=cfg.secret_key,
        same_site="lax",
        https_only=cfg.cookie_https_only,
        max_age=cfg.session_max_age,
    )

    @app.middleware("http")
    async def _security_headers(request, call_next):
        response = await call_next(request)
        path = request.url.path
        if path.startswith("/api/") or path.startswith("/admin") or path.startswith("/invite/"):
            response.headers.setdefault("Cache-Control", "no-store")
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("X-Frame-Options", "DENY")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        return response
    app.mount(
        "/static",
        StaticFiles(directory=str(Path(__file__).parent / "static")),
        name="static",
    )
    app.include_router(api_v1.router)
    app.include_router(chat.router)
    app.include_router(admin.router)
    app.include_router(pages.router)

    @app.get("/", include_in_schema=False)
    def root():
        return RedirectResponse("/admin", status_code=307)

    return app
