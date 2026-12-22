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
        len(norm) >= 16
        and invite is not None
        and invite["revoked_at"] is None
        and invite["used_count"] < invite["max_uses"]
    )
    cfg = request.app.state.config
    return templates.TemplateResponse(
        request=request,
        name="invite.html",
        context={
            "valid": valid,
            "label": invite["label"] if invite is not None else "",
            "invite_url": f"{cfg.public_url}/invite/{norm}",
            # Кнопка «Открыть в приложении»: схема vpnapp открывает Family VPN сразу.
            "deep_link": f"vpnapp://enroll?code={norm}",
            "apk_url": cfg.apk_url,
        },
        status_code=200 if valid else 404,
    )
