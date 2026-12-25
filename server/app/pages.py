from __future__ import annotations

from fastapi import APIRouter, Request
from fastapi.responses import HTMLResponse

router = APIRouter()


@router.get("/invite/{code}", response_class=HTMLResponse)
def invite_page(code: str, request: Request):
    # Вход по приглашениям убран: страница приглашения больше не существует,
    # любой код получает 404 (админка и генерация инвайтов в ней не затронуты).
    return HTMLResponse(content="Not Found", status_code=404)
