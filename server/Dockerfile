FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    HOME=/tmp

WORKDIR /srv/app

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app

# Непривилегированный пользователь (совпадает с владельцем ./data и группой ./shared на хосте).
USER 1000:1000

EXPOSE 8093
# Доверяем proxy-заголовкам только шлюзу docker-сети familyvpn_default (192.168.0.0/20),
# куда приходит nginx; nginx при этом перезаписывает X-Forwarded-For на $remote_addr.
CMD ["uvicorn", "app.main:create_app", "--factory", "--host", "0.0.0.0", "--port", "8093", "--proxy-headers", "--forwarded-allow-ips", "192.168.0.0/20"]
