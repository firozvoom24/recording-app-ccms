#!/bin/sh
set -eu

API_URL="${CCMS_API_URL:-}"
cat <<EOF > /usr/share/nginx/html/config.js
window.__CCMS_CONFIG__ = {
  apiBaseUrl: "${API_URL}"
};
EOF

exec nginx -g "daemon off;"
