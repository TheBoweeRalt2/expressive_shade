# Changelog

## 1.2.0 — Direct accessibility shade overlay

- Replaced the ordinary Activity-based shade launch with a full-screen Flutter view hosted directly in a `TYPE_ACCESSIBILITY_OVERLAY` window from the Accessibility Service.
- Consume the top-edge touch at `ACTION_DOWN`, collapse the stock shade, and open the custom shade on the same downward gesture.
- Keep the foreground gesture service running when the custom panel is hidden; the floating edge shortcut remains removed.
- Make Draw Over Other Apps optional for the main gesture-driven shade; Accessibility Service is the required permission.
- Keep accessibility window-content reading disabled; the fallback event detector uses SystemUI package/class metadata only.

## 1.1.0 — Swipe-first shade and installable CI builds

- Added an accessibility-event fallback that watches for the expanded Android SystemUI notification panel, dismisses it, and opens the custom shade. It does not read window content or notification text.
- Disabled the floating edge shortcut while keeping the foreground/accessibility service and top-edge gesture listener available.
- Prefer Android's wallpaper-derived Monet accent token, fall back to the wallpaper primary color, and refresh the palette when the app resumes.
- New installs default to System / Monet wallpaper colors.
- Build optimized, release-compiled APKs with a persistent CI signing certificate so later builds can install over the previous build.
- Publish a direct `ExpressiveShade-Debug.apk` Release asset and create a unique build tag for each successful workflow run. No ZIP artifact is uploaded.
