# Eclaro Academy — Design Direction

## Overview
The portal is an institutional academic workspace for Eclaro Academy students, faculty, and section monitors. The interface should feel calm, dependable, legible, and distinctly tied to the school's Soaring Eagles identity. The login page may express the brand more strongly; authenticated workflows prioritize task clarity and data readability.

## Colors
- Light page: `#F4F7FB`; light surface: `#FFFFFF`; light border: `#DCE4EE`.
- Dark page: `#08111F`; dark surface: `#101D30`; dark border: `#26394F`.
- Eclaro accent: `#A5CF45` in dark mode and a darker accessible green `#5F8E19` in light mode.
- Primary action: existing royal blue `#2858C7`.
- Semantic attendance/status colors remain owned by `static/css/app.css`.

## Typography
- Display/headings: Manrope, with Inter fallback.
- Body and form controls: Inter, system UI fallback.
- Keep headings concise and strongly hierarchical; body text uses comfortable 1.5–1.75 line-height.

## Layout
- Desktop login: two-column layout, branding/context left and sign-in form right.
- Tablet/mobile: one column with sign-in first, then school context.
- Panels size to their content; do not force equal heights or large empty regions.
- The authenticated application keeps its existing page and navigation structure.

## Elevation & Depth
- Use a restrained border and soft shadow for panels.
- Avoid neon glows, heavy glass blur, and stacked gradients.
- The login background may use a very low-opacity crest watermark, orbit lines, and network geometry.

## Shapes
- Panels: 13–16px radius.
- Inputs and buttons: 8–9px radius.
- Crest container: 10–11px radius.

## Components
- Primary actions use the existing royal-blue button.
- Inputs use theme-aware surfaces, borders, and visible focus rings.
- The password reveal control is a native button with an accessible changing label.
- Background motion is decorative only and never conveys required information.

## Motion
- One signature motion: the transparent Soaring Eagles crest rotates slowly behind the login panels.
- Network geometry and orbital rings provide restrained ambient depth.
- Panels and content reveal once as they enter view; pointer parallax and panel spotlight are subtle, pointer-only enhancements.
- All nonessential motion is disabled for `prefers-reduced-motion: reduce`.

## Do's and Don'ts
- Do keep the school's original crest and navy/green identity.
- Do ensure light mode has light panels and dark mode has dark panels.
- Do keep the authentication form and role instructions easy to scan.
- Don't use spinning foreground logos, fast animation, neon effects, or excessive decorative gradients.
- Don't alter authentication, role permissions, session behavior, or academic data logic for visual work.
