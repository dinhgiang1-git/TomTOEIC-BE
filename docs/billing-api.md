# Billing, Entitlements & VietQR/PayOS Payment API (Epic 1.5)

Migration: `V17__billing_and_entitlements.sql` (PostgreSQL schema `billing`: `plans`, `orders`, `subscriptions`).
All private endpoints set `Cache-Control: no-store`. Jackson omits `null` fields (`non_null`).

## Configuration (`app.billing.*`)

| Property | Env Variable | Default | Notes |
| :--- | :--- | :--- | :--- |
| `app.billing.payos-client-id` | `PAYOS_CLIENT_ID` | `""` | PayOS merchant client ID |
| `app.billing.payos-api-key` | `PAYOS_API_KEY` | `""` | PayOS API key |
| `app.billing.payos-checksum-key` | `PAYOS_CHECKSUM_KEY` | `""` | PayOS checksum key (used for payment & webhook HMAC-SHA256) |
| `app.billing.payos-base-url` | `PAYOS_BASE_URL` | `https://api-merchant.payos.vn` | PayOS API base URL |
| `app.billing.webhook-secret` | `BILLING_WEBHOOK_SECRET` | `""` | Optional webhook HMAC override; falls back to `payos-checksum-key` |
| `app.billing.stub-mode` | `BILLING_STUB_MODE` | auto (`!liveConfigured`) | Local stub fallback when PayOS keys are unset. Set `false` in production to disable `simulate-pay`. |
| `app.billing.return-url` | `BILLING_RETURN_URL` | `http://localhost:3000/nang-cap?status=success` | Redirect URL after payment |
| `app.billing.cancel-url` | `BILLING_CANCEL_URL` | `http://localhost:3000/nang-cap?status=cancel` | Redirect URL on cancel |
| `app.billing.order-expiry-minutes` | `BILLING_ORDER_EXPIRY_MINUTES` | `30` | Pending order lifetime |
| `app.billing.free-ai-daily-limit` | `BILLING_FREE_AI_DAILY_LIMIT` | `5` | Free tier AI daily quota |

## Seeded Plans

| Code | Tier | Price (VND) | Duration | AI Daily Limit |
| :--- | :--- | ---: | ---: | ---: |
| `PRO_MONTHLY` | `PRO` | 149,000 | 30 days | 60 |
| `PRO_QUARTERLY` | `PRO` | 349,000 | 90 days | 60 |
| `PRO_YEARLY` | `PRO` | 990,000 | 365 days | 60 |
| `INTENSIVE_MONTHLY` | `INTENSIVE` | 499,000 | 30 days | 200 |

## Endpoints

### `GET /api/billing/plans` (Public)
Returns active plans ordered by `sort_order`.
```json
{
  "plans": [
    {
      "code": "PRO_MONTHLY",
      "nameVi": "Pro Tháng",
      "nameEn": "Pro Monthly",
      "descriptionVi": "...",
      "descriptionEn": "...",
      "priceVnd": 149000,
      "durationDays": 30,
      "tier": "PRO",
      "aiDailyLimit": 60
    }
  ],
  "stubMode": true
}
```

### `GET /api/billing/me` (JWT required)
Returns caller's active entitlement, latest 20 subscriptions, and latest 20 orders.
```json
{
  "entitlement": {
    "tier": "FREE",
    "aiDailyLimit": 5,
    "canAccessPremiumExams": false
  },
  "subscriptions": [],
  "orders": [],
  "stubMode": true
}
```
When active (`PRO` or `INTENSIVE`), `entitlement.activeUntil` is an ISO-8601 UTC timestamp string (`2027-01-08T17:00:01Z`) and `canAccessPremiumExams` is `true`.

### `POST /api/billing/orders` (JWT required)
Request:
```json
{ "planCode": "PRO_MONTHLY" }
```
Response (`201 Created`):
```json
{
  "id": "01J...",
  "planCode": "PRO_MONTHLY",
  "planNameVi": "Pro Tháng",
  "planNameEn": "Pro Monthly",
  "tier": "PRO",
  "durationDays": 30,
  "amountVnd": 149000,
  "provider": "PAYOS",
  "providerOrderCode": "742000101",
  "checkoutUrl": "http://localhost:3000/nang-cap?status=success&orderCode=742000101&stub=true",
  "qrCode": "000201010212...",
  "status": "PENDING",
  "stubMode": true,
  "createdAt": "2026-12-09T17:00:01Z",
  "expiresAt": "2026-12-09T17:30:01Z"
}
```

### `GET /api/billing/orders/{id}` (JWT required, owner only)
Returns the order view (poll every ~3s until `status === "PAID"` or `"EXPIRED"`). Returns `404` if not owned by caller.

### `POST /api/billing/orders/{id}/simulate-pay` (JWT required, owner only, stub mode ONLY)
Marks a `PENDING` order as `PAID` and activates/stacks the subscription. Returns `403 Forbidden` whenever stub mode is disabled.

### `POST /api/billing/webhooks/payos` (Public, HMAC-SHA256 signed)
Verifies HMAC-SHA256 signature (`signature` field over alphabetically sorted `data` key-value pairs `k1=v1&k2=v2`, or `X-Webhook-Signature` / `X-PayOS-Signature` over raw body). Rejects invalid/missing signatures with `401 Unauthorized`.
- Locks the order row with `SELECT ... FROM billing.orders WHERE provider_order_code = :code FOR UPDATE`.
- Idempotent: replaying a webhook for an already `PAID` order returns `200 OK` with `{"received":true,"processed":false,"status":"PAID","orderId":"..."}` without extending subscription days.
- Subscription stacking: if user already has an `ACTIVE` subscription with `ends_at > now`, the new subscription starts at `current.ends_at` (`starts_at = current.ends_at`, `ends_at = starts_at + durationDays`).

### `POST /api/admin/billing/grant` (ADMIN role required)
Manually grants a subscription (stacks if user already has an active subscription).
Request:
```json
{
  "userId": "01J...",
  "planCode": "PRO_MONTHLY"
}
```
Or custom tier/duration:
```json
{
  "userId": "01J...",
  "tier": "INTENSIVE",
  "durationDays": 14,
  "aiDailyLimit": 200
}
```
Response (`201 Created`):
```json
{
  "subscription": {
    "id": "01J...",
    "tier": "PRO",
    "aiDailyLimit": 60,
    "startsAt": "2026-12-09T17:00:01Z",
    "endsAt": "2027-01-08T17:00:01Z",
    "status": "ACTIVE",
    "createdAt": "2026-12-09T17:00:01Z"
  },
  "entitlement": {
    "tier": "PRO",
    "activeUntil": "2027-01-08T17:00:01Z",
    "aiDailyLimit": 60,
    "canAccessPremiumExams": true
  }
}
```

### `GET /api/admin/billing/users/{userId}` (ADMIN role required)
Inspects a user's `BillingMeResponse` (entitlement, subscriptions, orders).
