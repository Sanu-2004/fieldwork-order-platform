#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
if [ -e .env ]; then
    echo 'Using the existing .env file.'
    exit 0
fi
umask 077
jwt_secret=$(openssl rand -base64 32)
db_password=$(openssl rand -base64 32)
admin_password=$(openssl rand -base64 32)
grafana_password=$(openssl rand -base64 32)
{
    printf 'JWT_SECRET=%s\n' "$jwt_secret"
    printf 'DB_PASSWORD=%s\n' "$db_password"
    printf 'ADMIN_EMAIL=admin@example.test\n'
    printf 'ADMIN_PASSWORD=%s\n' "$admin_password"
    printf 'GRAFANA_PASSWORD=%s\n' "$grafana_password"
} > .env
echo 'Created .env with local credentials.'
