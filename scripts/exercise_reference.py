#!/usr/bin/env python3
# Kitae for iPhone
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes docs/EXERCISES.md, a reference of Kitae's exercises grouped by muscle group.

For each exercise it lists the name, the library key, the muscles it works most and the ones that
help (as the muscle map shows them), the equipment where the name or key says it, and the pages
its steps and muscles were checked against. It reads what the apps ship, so run it again whenever
the library changes:

    python3 scripts/exercise_reference.py

It reads ios/Kitae/Database/Seed.json, ios/Kitae/Exercises/Muscles/ExerciseMuscles.json (written by
scripts/motions/muscles.js) and scripts/exercise_sources.json (the pages, by library key).
"""

import json
from pathlib import Path
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parent.parent

# The muscle groups in the order of the apps' chips (`muscleOrder` in ExerciseGroups.swift and
# Pages.kt), with the names they show and the targets stored under each. Back shows the upper
# back's and the lats' exercises, which stay apart as stored (`MuscleGroup.shown`).
GROUPS = [
    ("Chest", ["Chest"]), ("Back", ["UpperBack", "Lats"]), ("Shoulders", ["Shoulders"]),
    ("Biceps", ["Biceps"]), ("Triceps", ["Triceps"]), ("Forearms", ["Forearms"]), ("Traps", ["Traps"]),
    ("Lower back", ["LowerBack"]), ("Core", ["Core"]), ("Quads", ["Quads"]), ("Hamstrings", ["Hamstrings"]),
    ("Glutes", ["Glutes"]), ("Adductors", ["Adductors"]), ("Abductors", ["Abductors"]), ("Calves", ["Calves"]),
]

# The muscle map's regions as the apps name them (`Muscle` in ExerciseMotion.swift).
MUSCLES = {
    "quads": "quads", "hamstrings": "hamstrings", "glutes": "glutes", "calves": "calves",
    "chest": "chest", "abs": "abs", "obliques": "obliques", "lats": "lats", "traps": "traps",
    "lowerBack": "lower back", "frontDelts": "front delts", "sideDelts": "side delts",
    "rearDelts": "rear delts", "biceps": "biceps", "triceps": "triceps", "forearms": "forearms",
    "upperBack": "upper back", "adductors": "adductors", "abductors": "abductors",
}

# Equipment named by a key's first words, most specific first.
EQUIPMENT = [
    ("smith-machine", "Smith machine"), ("plate-loaded", "Plate-loaded machine"), ("machine", "Machine"),
    ("cable", "Cable"), ("barbell", "Barbell"), ("dumbbell", "Dumbbell"), ("kettlebell", "Kettlebell"),
    ("ez-bar", "EZ bar"), ("trap-bar", "Trap bar"), ("landmine", "Landmine"), ("band", "Band"),
    ("t-bar", "T-bar"), ("ghd", "Glute-ham developer"), ("weighted", "Added weight"),
]

# The same words in a name, where the key starts otherwise (like "decline-dumbbell-press").
NAMED = [
    ("smith machine", "Smith machine"), ("plate-loaded", "Plate-loaded machine"), ("machine", "Machine"),
    ("cable", "Cable"), ("barbell", "Barbell"), ("dumbbell", "Dumbbell"), ("kettlebell", "Kettlebell"),
    ("ez-bar", "EZ bar"), ("trap bar", "Trap bar"), ("landmine", "Landmine"), ("band", "Band"), ("t-bar", "T-bar"),
]

# Names that say the equipment without naming it.
MACHINES = ("leg press", "hack squat", "pec dec", "leg extension", "lying leg curl", "seated leg curl",
            "pendulum squat", "belt squat", "v-squat", "assisted")
CABLES = ("pull-down", "pulldown", "pushdown", "push down", "face pull", "lat prayer")

# Names for the sites cited most, for the links' text. Others show their domain.
SITES = {
    "strengthlog.com": "StrengthLog", "lifefitness.com": "Life Fitness", "shop.lifefitness.com": "Life Fitness",
    "nasm.org": "NASM", "pmc.ncbi.nlm.nih.gov": "PMC", "pubmed.gov": "PubMed", "exrx.net": "ExRx",
    "barbend.com": "BarBend", "fitnessvolt.com": "Fitness Volt", "acefitness.org": "ACE",
    "frontiersin.org": "Frontiers", "peerj.com": "PeerJ", "link.springer.com": "Springer",
}


def equipment(exercise):
    key, name = exercise["key"], exercise["name"].lower()
    for start, label in EQUIPMENT:
        if key == start or key.startswith(start + "-"):
            return label
    for word, label in NAMED:
        if word in name:
            return label
    if any(machine in name for machine in MACHINES):
        return "Machine"
    if any(cable in name for cable in CABLES):
        return "Cable"
    if not exercise["usesWeight"]:
        return "Body weight"
    return ""


def link(url, repeated):
    """A Markdown link to [url], its text the site's name, with the page's last word where a site repeats."""
    parts = urlparse(url)
    host = parts.netloc.removeprefix("www.")
    text = SITES.get(host, host)
    slug = [part for part in parts.path.split("/") if part]
    if repeated and slug:
        words = slug[-1].rsplit(".", 1)[0].replace("-", " ").replace("_", " ")
        text += f": {words}"
    return f"[{text}]({url})"


def sources(urls):
    hosts = [urlparse(url).netloc.removeprefix("www.") for url in urls]
    return ", ".join(link(url, hosts.count(host) > 1) for url, host in zip(urls, hosts))


def cell(text):
    return text.replace("|", "\\|")


def main() -> None:
    seed = json.loads((ROOT / "ios/Kitae/Database/Seed.json").read_text())["exercises"]
    muscles = {
        entry["key"]: entry
        for entry in json.loads((ROOT / "ios/Kitae/Exercises/Muscles/ExerciseMuscles.json").read_text())["exercises"]
    }
    cited = json.loads((ROOT / "scripts/exercise_sources.json").read_text())
    known = {target for _, targets in GROUPS for target in targets}
    unknown = sorted({e["target"] for e in seed} - known)
    if unknown:
        raise SystemExit(f"muscle groups missing from GROUPS: {unknown}")

    lines = [
        "*`scripts/exercise_reference.py` generates this file from `Seed.json`, `ExerciseMuscles.json`, "
        "and `scripts/exercise_sources.json`. To change it, edit those files and run "
        "`python3 scripts/exercise_reference.py`.*",
        "",
        "# Kamae's exercises",
        "",
        f"This page lists all {len(seed)} of Kamae's own exercises by muscle group, in the order of the "
        "apps' chips. \"Works most\" and \"Helps\" name the muscles that the exercise page's map shades.",
        "",
        "The key is the exercise's permanent ID. The apps find an exercise's animation, muscles, and "
        "energy by its key, so a key never changes, even when the exercise is renamed.",
        "",
        "The sources are the pages that the steps and muscles were checked against. ExRx blocks "
        "automated reads, so the few ExRx links come from search results, not from reading the pages.",
        "",
        "Groups: " + ", ".join(
            f"[{title}](#{title.lower().replace(' ', '-')})" for title, targets in GROUPS
            if any(e["target"] in targets for e in seed)
        ) + ".",
    ]
    for title, targets in GROUPS:
        exercises = sorted((e for e in seed if e["target"] in targets), key=lambda e: e["name"].lower())
        if not exercises:
            continue
        lines += ["", f"## {title}", "", f"{len(exercises)} exercises.", "",
                  "| Exercise | Key | Works most | Helps | Equipment | Sources |",
                  "|---|---|---|---|---|---|"]
        for exercise in exercises:
            work = muscles.get(exercise["key"], {"primary": [], "secondary": []})
            lines.append("| " + " | ".join([
                cell(exercise["name"]),
                f"`{exercise['key']}`",
                ", ".join(MUSCLES[m] for m in work["primary"]),
                ", ".join(MUSCLES[m] for m in work["secondary"]),
                equipment(exercise),
                sources(cited.get(exercise["key"], [])),
            ]) + " |")
    out = ROOT / "docs" / "EXERCISES.md"
    out.write_text("\n".join(lines) + "\n")
    print(f"{out}: {len(seed)} exercises")


if __name__ == "__main__":
    main()
