FROM python:3.13-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
RUN useradd --system --uid 10001 aman
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY aman ./aman
# encrypted chat attachments live here (a volume in docker-compose)
RUN mkdir -p /app/data/chat-files && chown -R aman /app/data
ENV AMAN_FILES_DIR=/app/data/chat-files
USER aman
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/v1/health').status==200 else 1)"
CMD ["uvicorn", "aman.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1", "--proxy-headers", "--forwarded-allow-ips", "*"]
