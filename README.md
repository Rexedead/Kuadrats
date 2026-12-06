# Kuadrats

<table>
  <tr>
    <td><img src="/docs/1.png" alt="Settings screen 1" width="120" /></td>
    <td><img src="/docs/2.png" alt="Settings screen 2" width="120" /></td>
  </tr>
</table>

A Hammerhead Karoo 2 / Karoo 3 map-layer extension that shows the [Squadrats](https://squadrats.com) grid on the ride map and marks the squares you collect during a ride.

## Features

- **Map layer** around your current position:
  - borders of **uncollected** squadrats (zoom 14) and squadratinhos (zoom 17); squares you collected earlier are not drawn;
  - squares **collected during the current ride** are shown by recoloring their borders.
- **Live collection** on the Karoo, two modes:
  - **Immediate**: a square counts on the first GPS fix inside it;
  - **Dwell**: a square counts after you stay inside it for N seconds (1–60, default 5).

  Collecting a squadratinho also collects the squadrat that contains it. Collection is stored locally only and does not change anything on the Squadrats website.
- **Squadrats login in a WebView**: the app captures the Bearer token and user id after you log in. You don't have to copy a token by hand.
- **Settings for each grid** (squadrats and squadratinhos):
  - line color for uncollected squares, with presets, a live preview and an opacity setting;
  - line width (1–12);
  - line color for squares collected this ride; set opacity to 0% to turn it off;
  - visible radius (defaults: 35 km for squadrats, 10 km for squadratinhos).
- **Redraw distance**: the grid is recalculated every N meters of travel (default 10 km), and also immediately after you collect a square.
- **Settings and cache changes apply to a running ride right away**, so you don't need to restart the ride.
- **Network fallback**: if the Karoo has no Wi-Fi, downloads go through the Karoo system, which uses the phone connected via the Hammerhead companion app.

If the token is missing, has expired, or the server rejects it (401/403), the login screen opens automatically. After you log in, the download is retried.

## Use

1. Open **Kuadrats** on the Karoo.
2. Tap **Log in to Squadrats** and sign in. The screen closes by itself once the token is captured.
3. Choose the collect mode, colors, widths and radii, then tap **Save**.
4. Tap **Update** to download your collected squares. Use Wi-Fi, or a phone paired through the Hammerhead app.
5. Start a ride and enable the **Kuadrats** map layer.

**Reset cache** deletes the downloaded squares and the local collection marks. With an empty cache, the map layer draws nothing.

## Limitations

- The `karoo-ext` map API supports only polylines and fixed-size symbols, not filled polygons. Squares are therefore shown as outlines.
- The Squadrats token is short-lived (about 1 hour). When it expires, **Update** reopens the login screen. The WebView keeps your session, so usually you won't have to type your password again.
- Squares collected during a ride are remembered in memory for as long as the map layer is running. If Karoo restarts the layer, their highlight is lost, but they still count as collected.
- Downloading over Bluetooth through the phone is slow for large GeoJSON files. Wi-Fi is recommended.
- The dwell timer restarts when a GPS fix lands in a different squadratinho, so GPS jitter at square edges can delay collection.