"""ASGI entry point: uvicorn aman.main:app"""
from .app import create_app

app = create_app()
