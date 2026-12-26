# Loopback by default; in isolated container network use --bind 0.0.0.0:18765
# and publish only to host loopback.
bind = "127.0.0.1:18765"
workers = 1
worker_class = "gthread"
threads = 4
timeout = 30
graceful_timeout = 15
keepalive = 3
limit_request_line = 2048
limit_request_fields = 32
limit_request_field_size = 4096
accesslog = None
errorlog = "-"
loglevel = "warning"
# Never log submitted request bodies or bearer credentials.
