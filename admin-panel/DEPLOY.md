# CCMS Admin Panel — Separate Deployment Guide

This folder is an independent **React + TypeScript + Vite** Admin Portal that connects directly to the `/backend` Spring Boot REST API over HTTPS with JWT authentication and role-based access control (`SUPER_ADMIN`, `ADMIN`, `MANAGER`).

## 1. Configure Backend CORS
On your deployed `/backend` server `.env`, allow the origin where this Admin Panel will be hosted:
```env
CCMS_CORS_ALLOWED_ORIGINS=https://admin.company.com
```
*(Or `*` during initial testing, then lock down to your exact admin domain.)*

## 2. Option A — Deploy via Docker (Any VPS / Cloud Run / Kubernetes)
```bash
cd admin-panel
CCMS_API_URL=https://ccms-api.company.com docker compose up -d --build
```
The container serves the built SPA on host loopback port `3000` (mapped to container port `80`). Publish it through an HTTPS reverse proxy. It injects `CCMS_API_URL` at runtime into `/config.js` without needing a rebuild when changing backend URLs.

## 3. Option B — Deploy Static Build to Any Web Host (Nginx, Cloudflare Pages, Vercel, Netlify, S3)
1. Configure `.env`:
   ```bash
   cp .env.example .env
   # Set VITE_API_BASE_URL=https://ccms-api.company.com
   ```
2. Build static assets:
   ```bash
   npm ci
   npm run build
   ```
3. Upload the generated `dist/` folder to your host, configuring SPA fallback to `index.html` (see `nginx.conf`).

## 4. Role Permissions in Admin Panel
- **SUPER_ADMIN**: Full access — create/edit users (including `ADMIN`), manage employees & manager hierarchy, issue device enrollment tokens, configure devices, filter & play all recordings, delete non-legal-hold recordings, view audit logs.
- **ADMIN**: Create/edit `ADMIN`, `MANAGER`, and `EMPLOYEE` accounts with details, assign managers, issue device enrollment tokens, manage device configs, filter & play all recordings, view audit logs.
- **MANAGER**: View dashboard KPIs, inspect direct-report team directory, filter & listen to call recordings for themselves and their assigned direct reports (user creation, enrollment tokens, device suspension, deletions, and audit logs are blocked).
