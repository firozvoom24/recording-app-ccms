# CCMS Backend Deployment Guide

This folder contains an independent **Java 21 + Spring Boot 3.4** REST backend with Flyway MySQL migrations, JWT authentication + refresh token rotation, role-based access control (`SUPER_ADMIN`, `ADMIN`, `MANAGER`, `EMPLOYEE`, `DEVICE`), single-use Android device enrollment tokens, local disk recording storage + SHA-256 verification, and OpenAPI/Swagger documentation.

## 1. Prerequisites on Your Server (Ubuntu 24.04 LTS / Debian)
- Docker + Docker Compose v2 (`docker compose version`), OR Java 21 + MySQL 8.0 if running directly via `java -jar`
- A writable server directory for audio recordings (`CCMS_LOCAL_STORAGE_DIR=/var/lib/ccms/recordings`)
- A domain pointing to your server (matching `CCMS_API_BASE_URL` configured in `/app/build.gradle.kts`, e.g., `https://ccms-api.company.com/`) and TLS certificates (e.g., Let's Encrypt Certbot)

## 2. Configure Environment Secrets
```bash
cd backend
cp .env.example .env
# Generate a strong 64-char JWT secret:
openssl rand -hex 32
```
Edit `.env` and fill in:
- `DB_USERNAME`, `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`
- `JWT_SECRET` (at least 32 characters)
- `CCMS_LOCAL_STORAGE_DIR=/app/ccms-recordings-storage` for Docker Compose, matching the persistent `ccms_recordings_data` volume. Use a host path such as `/var/lib/ccms/recordings` only for direct JAR deployment.
- `CCMS_BOOTSTRAP_ADMIN_EMAIL` and `CCMS_BOOTSTRAP_ADMIN_PASSWORD` (used only once on initial empty-database startup to create the `SUPER_ADMIN` user)

> **Never commit `.env` to git.**

## 3. Option A — Deploy with Docker Compose (Recommended)
```bash
docker compose --env-file .env up -d --build
docker compose logs -f backend
```
Verify health locally on the server:
```bash
curl -fsS http://127.0.0.1:8080/actuator/health
```

## 4. Option B — Build & Run Executable JAR Directly (Without Docker)
1. Ensure MySQL 8.0 has a `ccms` database and user matching `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.
2. Build the fat JAR:
   ```bash
   gradle bootJar
   ```
3. Run with exported environment variables:
   ```bash
   set -a; source .env; set +a
   java -jar build/libs/ccms-backend-1.0.0.jar
   ```
   > **Note for systemd services (`ProtectSystem=strict`):** If `/opt/...` is mounted read-only, either add `ReadWritePaths=/opt/weekstays/backend/ccms-recordings-storage` (or `ReadWritePaths=/var/lib/ccms`) in your `.service` unit file, or set `CCMS_LOCAL_STORAGE_DIR=/var/lib/ccms/recordings` in `.env` with `chown` to the service user.

## 5. Configure HTTPS Reverse Proxy (Nginx + Certbot)
```bash
sudo cp nginx/ccms.conf /etc/nginx/sites-available/ccms.conf
# Update server_name and SSL certificate paths inside /etc/nginx/sites-available/ccms.conf
sudo ln -s /etc/nginx/sites-available/ccms.conf /etc/nginx/sites-enabled/ccms.conf
sudo nginx -t && sudo systemctl reload nginx
```

## 6. Key API & Admin Documentation URLs
Once deployed at `https://your-domain/`:
- **Health check:** `GET /actuator/health`
- **Interactive API / Admin Swagger UI:** `https://your-domain/swagger-ui.html`
- **OpenAPI JSON spec:** `https://your-domain/v3/api-docs`
- **Admin Login:** `POST /api/v1/auth/login`
- **Issue Android Single-Use Enrollment Token (Admin):** `POST /api/v1/devices/enrollment-tokens`
- **Android Agent Endpoints:** `/api/v1/devices/enroll`, `/api/v1/devices/heartbeat`, `/api/v1/devices/config`, `/api/v1/calls`, `/api/v1/recordings/initiate`, `/api/v1/recordings/{id}/upload-authorize`, `/api/v1/recordings/{id}/complete`
- **Admin Reports & Playback:** `/api/v1/admin/dashboard`, `/api/v1/calls`, `/api/v1/recordings/{id}/play`, `/api/v1/audit-logs`

## 7. Database Backup & Restore
**Backup:**
```bash
docker exec ccms-mysql mysqldump -u"$DB_USERNAME" -p"$DB_PASSWORD" --single-transaction ccms | gzip > ccms_backup_$(date +%F).sql.gz
```
**Restore:**
```bash
gunzip < ccms_backup_YYYY-MM-DD.sql.gz | docker exec -i ccms-mysql mysql -u"$DB_USERNAME" -p"$DB_PASSWORD" ccms
```
