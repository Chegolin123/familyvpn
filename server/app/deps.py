from __future__ import annotations

from fastapi import Request

from . import db


def get_conn(request: Request):
    conn = db.connect(request.app.state.config.db_path)
    try:
        yield conn
    finally:
        conn.close()
