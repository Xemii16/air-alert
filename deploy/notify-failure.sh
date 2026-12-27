#!/usr/bin/env bash
set -euo pipefail

# Triggered by systemd ExecStopPost=-+/opt/air-alert/notify-failure.sh
# Sends an email with recent journal logs when the backend crashes, OOM-kills, or exits abnormally.
# Normal systemctl stop/restart sets SERVICE_RESULT=success (with SuccessExitStatus=143) and is skipped.

RESULT="${SERVICE_RESULT:-unknown}"
if [ "${RESULT}" = "success" ]; then
    exit 0
fi

# Respect systemd EnvironmentFile values if already exported; otherwise load backend.env safely.
if [ -z "${ALERT_EMAIL_ENABLED:-}" ] && [ -r /etc/air-alert/backend.env ]; then
    set -a
    # shellcheck disable=SC1091
    source /etc/air-alert/backend.env
    set +a
fi

if [ "${ALERT_EMAIL_ENABLED:-false}" != "true" ]; then
    exit 0
fi

SMTP_HOST="${ALERT_EMAIL_SMTP_HOST:-}"
SMTP_PORT="${ALERT_EMAIL_SMTP_PORT:-587}"
SMTP_USER="${ALERT_EMAIL_SMTP_USERNAME:-}"
SMTP_PASS="${ALERT_EMAIL_SMTP_PASSWORD:-}"
ALERT_TO="${ALERT_EMAIL_TO:-}"
ALERT_FROM="${ALERT_EMAIL_FROM:-${SMTP_USER}}"
SUBJECT_PREFIX="${ALERT_EMAIL_SUBJECT_PREFIX:-[Air Alert Backend]}"
COOLDOWN_MINUTES="${ALERT_EMAIL_COOLDOWN_MINUTES:-15}"
USE_SSL="${ALERT_EMAIL_SMTP_SSL:-false}"

if [ -z "${SMTP_HOST}" ] || [ -z "${SMTP_USER}" ] || [ -z "${SMTP_PASS}" ] || [ -z "${ALERT_TO}" ] || [ -z "${ALERT_FROM}" ]; then
    exit 0
fi

COOLDOWN_FILE="/opt/air-alert/.last-crash-alert"
COOLDOWN_SECONDS=$(( COOLDOWN_MINUTES * 60 ))
NOW_EPOCH="$(date +%s)"

if [ -f "${COOLDOWN_FILE}" ]; then
    LAST_EPOCH="$(cat "${COOLDOWN_FILE}" 2>/dev/null || echo 0)"
    if [[ "${LAST_EPOCH}" =~ ^[0-9]+$ ]] && (( NOW_EPOCH - LAST_EPOCH < COOLDOWN_SECONDS )); then
        exit 0
    fi
fi

if ! command -v curl >/dev/null 2>&1; then
    exit 0
fi

HOSTNAME_STR="$(hostname 2>/dev/null || echo unknown-host)"
TIMESTAMP_UTC="$(date -u +"%Y-%m-%dT%H:%M:%SZ")"
EXIT_CODE_STR="${EXIT_CODE:-unknown}"
EXIT_STATUS_STR="${EXIT_STATUS:-unknown}"
RECENT_LOGS="$(journalctl -u air-alert-backend -n 40 --no-pager 2>/dev/null || echo '(unable to read journal logs)')"

MAIL_FILE="$(mktemp)"
trap 'rm -f "${MAIL_FILE}"' EXIT

cat > "${MAIL_FILE}" <<EOF
From: ${ALERT_FROM}
To: ${ALERT_TO}
Subject: ${SUBJECT_PREFIX} Service stopped abnormally (${RESULT})
Date: $(date -R)
Content-Type: text/plain; charset=UTF-8

Air Alert Backend Crash / Service Failure Notification
------------------------------------------------------
Time (UTC): ${TIMESTAMP_UTC}
Host: ${HOSTNAME_STR}
Service Result: ${RESULT}
Exit Code: ${EXIT_CODE_STR}
Exit Status: ${EXIT_STATUS_STR}

Recent journal logs (last 40 lines):
${RECENT_LOGS}
EOF

SCHEME="smtp"
EXTRA_SSL_ARGS=(--ssl-reqd)
if [ "${USE_SSL}" = "true" ] || [ "${SMTP_PORT}" = "465" ]; then
    SCHEME="smtps"
    EXTRA_SSL_ARGS=()
fi

RCPT_ARGS=()
IFS=',; ' read -r -a RECIPIENTS <<< "${ALERT_TO}"
for addr in "${RECIPIENTS[@]}"; do
    if [ -n "${addr}" ]; then
        RCPT_ARGS+=(--mail-rcpt "${addr}")
    fi
done

if [ "${#RCPT_ARGS[@]}" -eq 0 ]; then
    exit 0
fi

echo "${NOW_EPOCH}" > "${COOLDOWN_FILE}" || true

curl -sS --max-time 20 \
    "${EXTRA_SSL_ARGS[@]}" \
    --url "${SCHEME}://${SMTP_HOST}:${SMTP_PORT}" \
    --mail-from "${ALERT_FROM}" \
    "${RCPT_ARGS[@]}" \
    --user "${SMTP_USER}:${SMTP_PASS}" \
    --upload-file "${MAIL_FILE}" >/dev/null 2>&1 || true
