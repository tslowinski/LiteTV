# Notifications from home devices

**English** · [Polski](notifications.pl.md)

LiteTV Pilot listens on port 8765 of the TV. A device on the local network (washer bridge, Home Assistant, a script) sends:

```bash
curl -X POST http://192.0.2.10:8765/notify \
  -H "X-Token: $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"Pralka","text":"Pranie zakończone"}'
```

The TV shows a 3-second ticker, the launcher bell gets an orange dot and swings, and the message is kept in the history (green button, at most 50).

LiteTV Pilot also adds its own entry, "Pogoda", when rain or snow is expected within 6 hours. It checks Open-Meteo every 30 minutes from 7:00 to 23:00, for the place set in the launcher's weather, and alerts once per spell of wet weather.

| Reply | Meaning |
|---|---|
| 204 | Stored |
| 400 | Bad JSON or too many headers |
| 403 | Missing or wrong token, or the sender is not on a private network |
| 404 | Other path or method |
| 413 | Body over 4 KB |

Read the token once over ADB and keep it in the sender's own secret storage:

```bash
adb shell content query --uri content://io.github.tslowinski.litetv.pilot.notify/token
```

Text is read as UTF-8, with a fallback to Windows-1250 for Polish characters sent by old Windows tools.
