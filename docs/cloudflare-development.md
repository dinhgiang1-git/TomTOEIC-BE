# Cloudflare development sharing

Prepared hostname: https://dinhgiang1.xyz. Existing tunnel HN_DINHGIANG_HUNGTHINH is Healthy with one Windows replica. Existing www.dinhgiang1.xyz route points to localhost5173 and is not changed.

Pending public routes in order:
1. Host dinhgiang1.xyz, path ^/api(/|$), service http://localhost:2929.
2. Host dinhgiang1.xyz, no path restriction, service http://localhost:3000.

The connector must run on the computer hosting those ports. No database, SSH or RDP port is routed. Browser requests go to HTTPS same-origin /api; cookies stay host-only and Lax. Public backend launch: from backend run .\run.ps1 -Public (loads existing credentials then sets exact HTTPS origin and Secure cookies). Local LAN launch remains .\run.ps1. Do not use public profile to promise HTTP LAN login. Forwarded headers accepted only from existing loopback trusted-proxy configuration.

FE remains a development server for temporary testing. It and BE and cloudflared must all be running; npm run dev alone starts only FE. Tunnel is currently Healthy; no new process/service installed or started by agent. Public-route creation awaits action-time confirmation. Google OAuth also needs exact https://dinhgiang1.xyz in the existing client's Authorized JavaScript origins; no OAuth key/client changed here. DNS/email/nameservers unrelated to these routes are left unchanged.

## Preferred launch command (user request)

From backend use .\mvnw.cmd spring-boot:run directly. Spring already imports optional:file:.env.local[.properties]; local env now sets COOKIE_SECURE=true, COOKIE_SAME_SITE=Lax and retains exact https://dinhgiang1.xyz in ALLOWED_ORIGINS. No -Public argument or wrapper required. Secure cookies target HTTPS domain testing; HTTP LAN login will not send Secure refresh cookies. Existing shell environment variables take precedence over file values; remove stale COOKIE_SECURE/COOKIE_SAME_SITE/ALLOWED_ORIGINS overrides if previously set. No application was started/restarted by agent.
