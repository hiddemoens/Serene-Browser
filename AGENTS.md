## In-app controls

- Use `SereneChrome.action` or `SereneChrome.icon` for buttons, tiles, and rows. Use `bindClick` when preserving a control's existing styling and `bindLongClick` for a long press. These handlers supply one haptic pulse using the current app strength and Android touch feedback setting.
- Keep haptics out of action callbacks. For custom input outside click listeners, use `SereneChrome.haptics` at the user action boundary. Ordinary webpage taps, scrolling, and programmatic updates stay quiet.
