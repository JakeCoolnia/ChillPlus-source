# ENGEL Fridge BLE protocol (MT45F family)

Recovered by decompiling the official Android app **ENGEL Fridge**
(`com.selon.www.MT45F`, by Suzhou Seitek Co., Ltd) with jadx 1.5.7.
APK SHA-256: `024b11e98313132701868577796e521f9165062e4681b7b78ece2ac75e44c537`
(fetched from APKPure 2026-12-01; read statically only, never installed).

Verified on a real ENGEL **MT45J** — reading and writing — see §7.

---

## 1. Transport

| Item | Value |
|---|---|
| Radio | Bluetooth Low Energy only. No Wi-Fi, no cloud, no account. (A `SocketClient`/Wi-Fi screen exists in the code but is dead leftover from a template app.) |
| BLE module | TI CC2541-class module using the generic `com.ble.ble` SDK (includes CC2541 OAD firmware-update code). |
| Advertised name | The official app only lists names containing **`MT45F`**; a real MT45J advertises as **`MT45J`** (see §7). |
| Service | `00001000-0000-1000-8000-00805f9b34fb` |
| Write (app → fridge) | `00001001-…` — write **without response** |
| Notify (fridge → app) | `00001002-…` — enable notifications (CCCD `0x2902`) |
| Other chars | `0x1003`, `0x1004`, `0x1005` are module-config registers of the SDK, not used for fridge control. |
| MTU | Default 23 → 20-byte payloads. App splits writes into 20-byte chunks with **50 ms** gaps. |
| Polling | **None.** The app never asks for status — the fridge **pushes** a status frame on `0x1002` by itself. |
| Connect timeout | 5 s; app uses auto-connect. |

## 2. Status frame (fridge → app)

52 bytes, **ASCII**, arriving as notifications of ≤20 bytes (typically 20 + 20 + 12)
that must be reassembled.

* Start of frame: a notification whose first two bytes are `'5' '0'` (`0x35 0x30`) and length ≥ 20.
* Keep appending notifications until you have 52 bytes.
* End of frame: bytes 50–51 are `\r\n` (`0x0D 0x0A`).
* Validation: every byte 0–49 must be ≥ `'0'` (0x30), **except bytes 4–5** (raw binary). Otherwise drop the frame.

### Byte map

| Bytes | Field | Encoding |
|---|---|---|
| 0–1 | Header | `"50"` |
| 2 | Flags A (1 hex digit) | bit0 = **power on**, bit1 = **buzzer on** |
| 3 | Flags B (1 hex digit) | bit0 = **compressor running**, bit1 = **door open**, bit2 = **°C mode** (0 = °F), bit3 = USB |
| 4–5 | **PIN / lock code** | **raw binary** big-endian u16 (`b4*256 + b5`). `"00"` (0x30 0x30) = no PIN. |
| 6–9 | Cabinet temp, °F | S16 field (below) |
| 10–13 | Cabinet temp, °C | S16 field |
| 14–17 | Input voltage | U16 field, **× 0.1 V**. > 32.0 V → app shows "AC" (on mains). |
| 18–21 | Set-point, °F | S16 field |
| 22–25 | Set-point, °C | S16 field |
| 26–29 | Battery protection | 0 = Off, 1 = Low (9.6 V), 2 = Med (10.2 V), 3 = High (11 V) |
| 30–33 | Display brightness | 0 = Low, 1 = M1, 2 = M2, 3 = High |
| 34–37 | Serial no. | S16 field |
| 38–41 | PCB temperature | S16 field |
| 42–45 | Sub temp, °F | S16 field (second sensor/zone; not shown in app UI) |
| 46–49 | Sub temp, °C | S16 field |
| 50–51 | Terminator | `\r\n` |

Voltage thresholds for levels 1–3 come from ENGEL's catalogue, not the code; the app only labels them Off/Low/Mid/High.

### 4-character numeric fields

Each field is 4 ASCII hex digits `L1 L2 H1 H2` = **low byte first, then high byte** (little-endian, hex-as-text).

* **U16** (voltage): `value = hex(L1L2) + 256 * hex(H1H2)`
* **S16** (temps etc.) as the app decodes it: `v = hex(L1L2)`; if `hex(H1H2) > 0` then `v -= 256`.
  In practice the high byte is `"00"` for ≥ 0 and `"FF"` for negative.

Examples: `"F6FF"` → low = 0xF6 = 246, high = 0xFF → 246 − 256 = **−10 °C**. `"0400"` → **4 °C**.

## 3. Commands (app → fridge)

There are **no opcodes**. To change anything, the app:

1. Takes a copy of the **last valid 52-byte status frame** it received.
2. Edits the relevant ASCII byte(s).
3. Writes the whole 52 bytes back to `0x1001` (20 + 20 + 12, 50 ms apart).

The fridge applies the frame and its next status push reflects the change. The app shows
"sending…" for up to 2 s and treats a matching status as confirmation.

| Action | Edit to the copied frame |
|---|---|
| Power on/off | byte 2: set/clear bit0 (`hex digit \| 1` or `& 0xE`) |
| Buzzer on/off | byte 2: set/clear bit1 (`\| 2` / `& 0xD`) |
| °C / °F | byte 3: set/clear bit2 (`\| 4` / `& 0xB`) |
| Set temperature (°C mode) | bytes 22–25 = S16 of new value: `hex2(v & 0xFF)` + (`"FF"` if v < 0 else `"00"`) |
| Set temperature (°F mode) | bytes 18–21, same encoding |
| Battery protection | byte 27 = `'0'`..`'3'` |
| Brightness | byte 31 = `'0'`..`'3'` |

Only the set-point for the **current unit** is written; the fridge derives the other.
Hex digits are uppercase (`0-9A-F`).

### Set-point limits enforced by the app

* °C: **−18 … +10**
* °F: **0 … 50**

## 4. PIN lock

If bytes 4–5 are non-zero, the app asks the user for that PIN before opening the control
screen. **The check is done entirely on the phone** — the fridge sends its PIN in every
status frame and accepts commands regardless. It's a UI lock, not security. A third-party
app can show or ignore it; a nice touch is to still prompt before allowing changes.
(The app has no code to *set* the PIN; it's presumably set on the fridge's panel.)

## 5. Other app behaviour (for feature parity)

* Logs cabinet °C to a local SQLite DB every 10 min (chart tab). Nothing leaves the phone.
* Only network call: scraping its own Play Store page to check for updates.
* "Troubleshooting" screens are static error-code / problem lists (`ProblemList`, `ErrorCodeAdapter`).
* Dead code: a 5-byte opcode protocol (`20 Bx 00 00 Bx`, `20 Ax…`, `20 Cx…`, `01 02/03…`) is
  defined but never called — likely another Seitek model. Ignore unless the hardware stops matching.

## 6. Sketch: Python (bleak) reader

```python
import asyncio
from bleak import BleakScanner, BleakClient

WRITE = "00001001-0000-1000-8000-00805f9b34fb"
NOTIFY = "00001002-0000-1000-8000-00805f9b34fb"

def s16(f): v = int(f[0:2], 16); return v - 256 if int(f[2:4], 16) else v
def u16(f): return int(f[0:2], 16) + 256 * int(f[2:4], 16)

buf = bytearray()
def on_notify(_, data: bytearray):
    global buf
    if len(data) >= 20 and data[:2] == b"50":
        buf = bytearray(data)
    elif buf:
        buf += data
    if len(buf) == 52 and buf[50:52] == b"\r\n":
        t = buf.decode("latin-1")
        a, b = int(t[2], 16), int(t[3], 16)
        print(dict(power=bool(a & 1), compressor=bool(b & 1), door=bool(b & 2),
                   celsius=bool(b & 4), temp_c=s16(t[10:14]), set_c=s16(t[22:26]),
                   volts=u16(t[14:18]) / 10, batt_prot=int(t[26:30][:2], 16),
                   pin=buf[4] * 256 + buf[5] if buf[4:6] != b"00" else 0))
        buf = bytearray()

async def main():
    dev = await BleakScanner.find_device_by_filter(lambda d, ad: d.name and "MT45F" in d.name)
    async with BleakClient(dev) as c:
        await c.start_notify(NOTIFY, on_notify)
        await asyncio.sleep(30)

asyncio.run(main())
```

## 7. Hardware test results (ENGEL MT45J)

Tested with Chill+ on an Android phone against a real MT45J freezer.

### Confirmed

- **GATT layout matches**: service `0x1000`, notify `0x1002` (CCCD write works), write `0x1001`.
- **No polling needed**: frames arrive as soon as notifications are enabled, roughly **every 1–2.5 s**,
  sometimes in bursts.
- **Frame format matches** §2, and the decoded values match the fridge's own display.
- **Bytes 4–5 are the PIN** on the MT45J too. As in §4, the fridge sends its PIN to any phone that
  connects, so the lock only stops casual use of the app.
- **Writing works** exactly as in §3 (an edited copy of the last frame, 20 + 20 + 12 byte writes):

| Control | Result |
|---|---|
| Display brightness | ✅ confirmed by the fridge within ~0.2–1.5 s, display visibly dims |
| Power off / on | ✅ 12 of 12 confirmed in a row (with resend, below) |
| Buzzer on / off | ✅ |
| Door sensor (byte 3 bit 1) | ✅ reliably follows the lid |
| Set-point, °C/°F, battery protection | not yet tested |

- **Off state** (from the fridge's button or remotely) looks the same: byte 2 bit 0 = 0, compressor
  bit 0, and **byte 3 bit 3 ("USB") = 0** — that bit follows the fridge's power.
- Echoing a frame with the door bit set is harmless (the fridge treats it as read-only).
- Voltage reads **~0.6 V lower while the compressor runs** (e.g. 13.0 V idle vs 12.4 V running):
  the "voltage reads low" complaint about the official app is real load sag.

### Things the official app gets wrong

- **Advertised name is `MT45J`**, which the official app's `MT45F` filter doesn't match.
  Chill+ matches `MT` + two digits (and service `0x1000` if advertised).
- **The module streams bytes, not frames.** Notifications are 20-byte slices of a continuous stream,
  so one notification can hold the end of one frame and the start of the next, e.g.
  `0064002500
503D··FD` (`··` = the two raw PIN bytes). Parse frames from a byte stream: find
  `"50"`, check `
` at +50, validate. The official app's per-notification logic drops these.
- **Writes can be lost.** Write-without-response has no delivery receipt; on a weak link a command
  sometimes never arrives. Resend if the next status frames don't show the change (Chill+: up to
  2 resends, 1.2 s apart).
- **Range is short.** Links at around −85 to −90 dBm drop every 30 s or so (Android reports
  supervision timeout, status 8); next to the fridge (around −70 dBm) they're stable. After a drop,
  fresh direct connections (what the vendor SDK does) reconnect in seconds; Android's background
  "auto connect" sometimes gives up.

### Still to confirm

1. Set-point writes (bytes 22–25), °C/°F switch, battery protection.
2. Battery-protection level → voltage mapping (0–3) on the MT45J.
3. Voltage reading vs. a multimeter.
4. The "serial" and second-sensor fields (the second sensor reads near ambient on a single-zone MT45J).
