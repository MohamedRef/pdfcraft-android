"""Pack a training checkpoint as the app's Arabic model: python3 pack.py <checkpoint> <output>

Run in the work folder of README.md.
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile

checkpoint, output = sys.argv[1:3]


def run(*command):
    subprocess.run(command, check=True, stderr=subprocess.DEVNULL)


with tempfile.TemporaryDirectory() as folder:
    whole, part = os.path.join(folder, "whole"), os.path.join(folder, "ara.")
    run("lstmtraining", "--stop_training", "--convert_to_int", "--continue_from", checkpoint,
        "--traineddata", "start/ara/ara.traineddata", "--model_output", whole)
    run("combine_tessdata", "-u", whole, part)
    # settings for the old recognizer; tessdata_fast has none either
    if os.path.exists(part + "config"):
        os.remove(part + "config")
    alphabet = part + "lstm-unicharset"
    with open(alphabet, encoding="utf-8") as f:
        text = f.read()
    # the fifth property is the direction: 5 is an Arabic number, 2 a number like 0-9
    text, digits = re.subn(r"(?m)^([٠-٩] \d+ \S+ \w+ \d+) 5 ", r"\1 2 ", text)
    if digits != 10:
        sys.exit(f"the alphabet has {digits} Arabic digits, not 10")
    with open(alphabet, "w", encoding="utf-8") as f:
        f.write(text)
    run("combine_tessdata", part)
    shutil.copy(part + "traineddata", output)
print(output, os.path.getsize(output), "bytes")
