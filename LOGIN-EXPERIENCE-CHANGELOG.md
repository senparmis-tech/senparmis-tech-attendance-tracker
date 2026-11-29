# Login Experience Update

## Files changed
- `templates/login.html`: refreshed semantic login layout, decorative ambient layers, reveal hooks, and password visibility control.
- `templates/base.html`: explicit persisted `light` / `dark` theme initialization and toggle state.
- `static/css/eclaro-login-experience.css`: theme-aware surfaces, background crest rotation, orbit/network backdrop, responsive layout, focus and hover states, reduced-motion handling.
- `static/img/eclaro_eagle_watermark.png`: transparent watermark derived from the official Eclaro Academy crest.
- `DESIGN.md`: durable design intent and motion rules.

## Authentication contract preserved
- POST target remains `url_for('login')`.
- CSRF hidden field remains `csrf_token()`.
- `username` and `password` field names remain unchanged.
- Existing `username` value, `has_teachers`, and `error` template variables remain supported.
- Password visibility remains a client-side input-type toggle.
- No Flask routes, authentication checks, database code, role permissions, or session logic were changed.

## Motion and accessibility
- Slow background-only crest rotation and orbit geometry.
- One-time IntersectionObserver reveals with visible fallback when JS is unavailable.
- Fine-pointer parallax and panel spotlight only.
- `prefers-reduced-motion` disables all decorative movement and reveals.
- Decorative background layers are hidden from assistive technology and do not receive pointer events.
- Mobile layout places the sign-in form first and stacks the panels.
