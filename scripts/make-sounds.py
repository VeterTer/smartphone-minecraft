#!/usr/bin/env python3
"""Render original synthesized MineOS UI sounds (Python standard library + FFmpeg)."""
from pathlib import Path
import array
import io
import json
import math
import random
import subprocess
import wave

ROOT = Path(__file__).resolve().parents[1] / "common/src/main/resources/assets/smartphone"
SOUNDS = {
    "open": [(450,.11),(680,.16)], "lock": [(620,.07),(390,.13)], "unlock": [(520,.06),(810,.11),(1040,.12)],
    "tap": [(1050,.055)], "send": [(750,.07),(1160,.11)], "message": [(625,.105),(929,.19)],
    "ring_0": [(520,.18),(655,.18),(780,.32)], "ring_1": [(735,.14),(890,.14),(735,.29)],
    "ring_2": [(445,.24),(550,.18),(675,.27)], "ringback": [(440,.44),(495,.13)],
    "ended": [(545,.08),(395,.18)], "busy": [(320,.12),(270,.09)], "shutter": [(210,.065),(350,.11)],
    "speaker": [(680,.065),(515,.08)],
}
RATE = 24000

def synthesize(name, seq):
    pcm = array.array("h")
    noise = random.Random(name)
    for frequency,length in seq:
        for i in range(round(RATE*length)):
            t=i/RATE
            envelope=min(1, t/.008)*max(0.,1-t/length)**1.5
            phase=2*math.pi*frequency*t
            tone=.77*math.sin(phase)+.17*math.sin(2*phase)+.06*math.sin(3*phase)
            if name=="shutter": tone=tone*.25+noise.uniform(-.7,.7)
            pcm.append(round(8900*envelope*tone))
        pcm.extend([0]*round(.025*RATE))
    raw=io.BytesIO()
    with wave.open(raw,"wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(pcm.tobytes())
    subprocess.run(["ffmpeg","-loglevel","error","-y","-i","pipe:0","-c:a","libvorbis","-q:a","4",
                    str(ROOT/"sounds"/(name+".ogg"))],input=raw.getvalue(),check=True)

ROOT.joinpath("sounds").mkdir(parents=True,exist_ok=True)
for name,seq in SOUNDS.items():synthesize(name,seq)
(ROOT/"sounds.json").write_text(json.dumps({name:{"sounds":["smartphone:"+name]} for name in SOUNDS},indent=2)+"\n")
