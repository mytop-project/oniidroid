"""Check both passes against the navigation inventory, retaining partial results."""
import json
import os
from pathlib import Path
from PIL import Image

root = Path("app/build/screen-walk")
root.mkdir(parents=True, exist_ok=True)
screens = {}
errors = []
for theme in ("dark", "light"):
    manifest = root / theme / "inventory.json"
    if not manifest.exists():
        errors.append(f"Missing {theme} inventory")
        continue
    for row in json.loads(manifest.read_text()):
        screen = screens.setdefault(row["id"], {
            "id": row["id"], "section": row["section"], "label": row["label"], "captures": {},
        })
        file = root / theme / row["file"]
        if not row["shown"] or not file.exists():
            continue
        with Image.open(file) as image:
            if image.size != (1920, 1080) or image.convert("RGB").getcolors(1) is not None:
                errors.append(f"Wrong size {image.size} or blank capture {file}")
                continue
        screen["captures"][theme] = str(file.relative_to(root))

required = {"home", "pc-games", "retro-games", "apps", "search", "quick-menu", "game-compatibility-rom", "game-compatibility-pc", "pc-games-all", "quick-menu-plugins", "quick-menu-plugin-detail", "permissions-review", "accounts-connected-detail"}
if required - screens.keys() or not any(key.startswith("settings/") for key in screens):
    errors.append("Incomplete Gaming Mode inventory")
(root / "inventory.json").write_text(json.dumps(list(screens.values()), indent=2) + "\n")
with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
    print("| Screen | Dark | Light |\n|---|---|---|", file=summary)
    for key, screen in screens.items():
        captures = screen["captures"]
        print(f"| {key} | {captures.get('dark', 'missing')} | {captures.get('light', 'missing')} |", file=summary)
        if len(captures) != 2:
            errors.append(f"Incomplete captures for {key}")
if errors:
    raise SystemExit("\n".join(errors))
