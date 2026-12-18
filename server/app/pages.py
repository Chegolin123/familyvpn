from __future__ import annotations

from pathlib import Path

from fastapi import APIRouter, Depends, Request
from fastapi.responses import HTMLResponse
from fastapi.templating import Jinja2Templates

from . import security
from .deps import get_conn

templates = Jinja2Templates(directory=str(Path(__file__).parent / "templates"))
router = APIRouter()


@router.get("/invite/{code}", response_class=HTMLResponse)
def invite_page(code: str, request: Request, conn=Depends(get_conn)):
    norm = security.normalize_code(code)
    invite = conn.execute("SELECT * FROM invites WHERE code = ?", (norm,)).fetchone()
    valid = (
        invite is not None
        and invite["revoked_at"] is None
        and invite["used_count"] < invite["max_uses"]
    )
    cfg = request.app.state.config
    return templates.TemplateResponse(
        request=request,
        name="invite.html",
        context={
            "code": security.format_code(norm),
            "code_raw": norm,
            "valid": valid,
            "deep_link": f"vpnapp://enroll?code={norm}",
            "landing_url": f"{cfg.public_url}/invite/{norm}",
            "label": invite["label"] if invite is not None else "",
        },
        status_code=200 if valid else 404,
    )
