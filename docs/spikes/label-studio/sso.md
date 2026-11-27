# Label Studio sign-in through the gate

Goal: annotators sign in once, with Box (USF), and land in a dataset's Label Studio already signed in: no Label Studio password, invite link or signup. Checked 2026-11-24 with Label Studio **1.23.2** on Postgres 17 and Caddy **2.10.2**, local Docker, a fake gate; test users only.

## Why

- One instance per dataset means one account per annotator per dataset.
- Label Studio CE has **no password reset**: no reset URL, and the mail backend defaults to `dummy`. A forgotten password needs an operator.
- With the gate's user, the Label Studio user is the VidStream user (same email): annotations need no account mapping.

## How

The gate answers 200 with `X-Vidstream-User: <email>`; Caddy copies it to Label Studio. A middleware in the patched image logs that user in (Django `RemoteUserMiddleware` + `RemoteUserBackend`), creating them on first visit.

```caddyfile
route {
	# In this order: drop any user the client sent, then ask the gate.
	request_header -X-Vidstream-User
	forward_auth web:8080 {
		uri /internal/gate
		copy_headers X-Vidstream-User
	}
	reverse_proxy ls-a:8000 {
		header_up X-Vidstream-Gate {$GATE_SECRET}
	}
}
```

The middleware:
- trusts the user header only with the right `X-Vidstream-Gate` secret (constant-time compare), and only as a single email: uwsgi joins a client's `X_Vidstream_User` to it ([k3s.md](../k3s.md));
- on first sign-in, sets `username`, an unusable password, membership of the one organization (`org.add_user`) and the active organization;
- sets `session['last_login']`.

It is added at the end of `core/settings/label_studio.py`, right after `AuthenticationMiddleware`. A separate settings module that imports it fails at startup: that module reads `settings.SENTRY_DSN` while it loads.

## Results

| Test | Result |
|---|---|
| Header + secret | User created (org member, unusable password); `whoami` and `/api/projects` 200 |
| Header without the secret, or a wrong one | 401 |
| Same cookie, header names another user | Session switches to that user |
| Label Studio session cookie, no header | 401: a stolen Label Studio cookie is useless |
| Through Caddy: no VidStream session | 401 |
| Through Caddy: client sends a user and a secret | Ignored; the gate's user is used |
| Pages, `POST` with CSRF token, logout | 200, 201; after logout the next request signs in again |
| Login page while signed in | 302 to the app |
| `LABEL_STUDIO_USERNAME` + `LABEL_STUDIO_USER_TOKEN` + `LABEL_STUDIO_ENABLE_LEGACY_API_TOKEN=true` | `label-studio init` (run by `label-studio-uwsgi`) creates a superuser with that token and an unusable password; `Authorization: Token …` works |

## Pitfalls found

| Pitfall | Effect | Fix |
|---|---|---|
| `session['last_login']` is set only by Label Studio's signup | Its inactivity timeout logs a header user out on every request (401) | The middleware sets it |
| `copy_headers` keeps a client's header when the gate's 200 has none | Impersonation of any user, admin included (reproduced) | `request_header -X-Vidstream-User` first |
| `request_header` runs after `forward_auth` by default | It removes the copied user: everyone gets 401 | Both inside `route { }` |
| Containers on a shared network reach Label Studio directly, e.g. a webhook of another dataset's instance with a forged header | Impersonation without the gate | The gate secret; and one network per dataset (not tested) |

## Other findings

- Label Studio's API has no CSRF check (`core.middleware.DisableCSRF`); it relies on `SameSite=Lax` cookies. `vs_session` is `Lax` too, so a cross-site request fails at the gate. Unchanged by this.
- Startup crashed with `Segmentation fault` in 3 of 6 starts (exit 139), worse than the 3 of 16 in [deploy.md](deploy.md). Keep `restart: unless-stopped`; tests with a real instance retry its start.
- At start, Label Studio checks `pypi.org` for a newer version.

## Consequences for the build

- Patched image: the middleware, plus an IT on a real instance (header sign-in, every forgery above). A Label Studio upgrade that breaks it fails the build, as the `next_task.py` assert does.
- The gate returns the member's email in `X-Vidstream-User`.
- No invite links or Label Studio accounts to manage (#119, #120).
- Per dataset: one network (the instance, Caddy, web, Garage), so instances cannot reach each other.
- The server calls Label Studio with a fixed admin token from the environment: no personal access token to create, no access-token refresh (#115).
