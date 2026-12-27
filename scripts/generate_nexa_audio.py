#!/usr/bin/env python3
"""Generate original, short Nexa Connect notification and call tones."""
import math, os, struct, subprocess, tempfile, wave
from pathlib import Path

ROOT = Path("app/src/main/res/raw")
ROOT.mkdir(parents=True, exist_ok=True)
RATE = 44100

def silence(seconds):
    return [0.0] * int(RATE * seconds)

def note(freq, seconds, amp=0.2, decay=4.0, harmonics=(1.0, 0.28, 0.08)):
    out = []
    count = int(RATE * seconds)
    for i in range(count):
        t = i / RATE
        env = math.exp(-decay * t)
        value = sum(h * math.sin(2 * math.pi * freq * (k + 1) * t)
                    for k, h in enumerate(harmonics))
        out.append(amp * env * value)
    return out

def render(name, parts):
    samples = [v for part in parts for v in part]
    fade = min(int(RATE * 0.012), len(samples) // 2)
    for i in range(fade):
        samples[i] *= i / max(1, fade)
        samples[-1-i] *= i / max(1, fade)
    peak = max((abs(x) for x in samples), default=1.0) or 1.0
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
        wav_path = tmp.name
    try:
        with wave.open(wav_path, "wb") as wav:
            wav.setnchannels(1)
            wav.setsampwidth(2)
            wav.setframerate(RATE)
            wav.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, x / peak * 0.88)) * 32767)) for x in samples))
        target = ROOT / (name + ".mp3")
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav_path,
                        "-ac", "1", "-codec:a", "libmp3lame", "-b:a", "96k",
                        str(target)], check=True)
    finally:
        os.unlink(wav_path)

render("nexa_message_notification", [
    note(1046.50, .18, .22, 7), silence(.045),
    note(1318.51, .30, .20, 5.5), silence(.04)])
render("nexa_connection_request", [
    note(659.25, .21, .19, 4.5), silence(.05),
    note(783.99, .21, .19, 4.5), silence(.05),
    note(987.77, .36, .21, 4)])
render("nexa_incoming_voice_call", [
    note(523.25, .34, .18, 2.5), silence(.08),
    note(659.25, .34, .18, 2.5), silence(.08),
    note(783.99, .34, .18, 2.5), silence(.20)])
render("nexa_incoming_video_call", [
    note(587.33, .23, .20, 3), silence(.04),
    note(739.99, .23, .20, 3), silence(.04),
    note(880.00, .40, .22, 2.8), silence(.10),
    note(739.99, .27, .17, 3.5)])
render("nexa_outgoing_ringback", [
    note(440.00, .40, .17, 1.5), silence(.16),
    note(554.37, .40, .17, 1.5), silence(.95)])
print("Generated five Nexa MP3 sound assets.")
