# Use on hosts whose default Python is older than the runner supports.
FROM python:3.12-slim-bookworm
WORKDIR /opt/foodrecords-sync
COPY requirements.txt .
RUN pip install --no-cache-dir --require-hashes --only-binary=:all: -r requirements.txt \
    && groupadd -g 18765 foodrecords-sync \
    && useradd --uid 18765 --gid 18765 --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin foodrecords-sync \
    && install -d -o 18765 -g 18765 -m 0700 /var/lib/foodrecords-sync
COPY sync_server.py gunicorn.conf.py food_catalog_v1.json ./
ENV FOODRECORDS_DB=/var/lib/foodrecords-sync/foodrecords.sqlite3 \
    PYTHONDONTWRITEBYTECODE=1
USER 18765:18765
EXPOSE 18765
CMD ["sh", "-c", "umask 077; python sync_server.py init && exec gunicorn -c gunicorn.conf.py --bind 0.0.0.0:18765 sync_server:application"]
