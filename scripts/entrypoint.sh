#!/bin/sh
# Đặt tại scripts/entrypoint.sh. Chỉ dùng cho môi trường dev trong Docker.
# Chạy ứng dụng, đồng thời theo dõi src/ (kiểm tra mỗi 2 giây như StatReloader của Django).
# Khi có file đổi: biên dịch lại, Spring Boot DevTools thấy class mới thì tự khởi động lại.

snapshot() {
  find src -type f -exec stat -c '%n %Y %s' {} + 2>/dev/null | sort
}

./mvnw spring-boot:run &
APP=$!

trap 'kill -TERM "$APP" 2>/dev/null; wait "$APP"; exit 0' TERM INT

last=$(snapshot)
while kill -0 "$APP" 2>/dev/null; do
  sleep 2
  current=$(snapshot)
  if [ "$current" != "$last" ]; then
    last=$current
    echo "[dev] Phát hiện thay đổi trong src/, đang biên dịch lại..."
    ./mvnw -q compile || echo "[dev] Biên dịch lỗi, app giữ nguyên bản cũ."
  fi
done
