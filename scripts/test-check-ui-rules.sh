#!/usr/bin/env bash
# Fixture test for scripts/check-ui-rules.sh (docs/SPEC.md 7k, "Notices";
# mytop-project/tracker#485, final design test 7): each rule fails on a file that
# breaks it, an allowlisted path does not, and a clean tree passes.
set -eu
here="$(cd "$(dirname "$0")" && pwd)"
check="$here/check-ui-rules.sh"
tmp="$(mktemp -d)"
trap 'rm -rf -- "${tmp:?}"' EXIT

fixture() { # rule file content
    local dir="$tmp/$1"
    mkdir -p "$dir/$(dirname "$2")"
    printf '%s\n' "$3" > "$dir/$2"
}

fixture toast app/src/main/kotlin/A.kt 'Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()'
fixture error-colour shell-gamepad/src/main/kotlin/A.kt 'val c = MaterialTheme.colorScheme.error'
fixture empty-run app/src/main/kotlin/A.kt 'ActionItem(id = "x", title = "x", run = {})'
fixture warning-text app/src/main/kotlin/A.kt 'TextBlockItem("w", "WARNING: this is risky")'
fixture hex-colour app/src/main/kotlin/A.kt 'val c = Color(0xFF123456)'
fixture deleted-names shell-gamepad/src/main/kotlin/A.kt 'MenuHint("Working")'
fixture banned-words app/src/main/kotlin/A.kt 'Notice(NoticeTone.Caution, "The sandbox did not start")'
fixture text-fields app/src/main/kotlin/A.kt 'BasicTextField(value = v, onValueChange = {})'
fixture formatters app/src/main/kotlin/A.kt 'val s = String.format("%.1f GB", b / 1e9)'
fixture hint-tip shell-gamepad/src/main/kotlin/A.kt 'HintTip("Why") { Text("Row") }'
fixture permission-titles plugin-host/src/main/kotlin/A.kt 'PluginPermission("x", PermissionTier.DANGEROUS, "Run adb commands")'
fixture raw-dialog shell-gamepad/src/main/kotlin/A.kt 'Dialog(onDismissRequest = onDismiss) { Text("Pick") }'
fixture copy-budget app/src/main/kotlin/A.kt 'ActionItem(id = "x", title = "A title that runs well past the forty character budget")'
fixture literal-text shell-gamepad/src/main/kotlin/A.kt 'Text("Loading")'
fixture catalog-literals runtime-common/src/main/kotlin/A.kt 'ActionItem(id = "x", title = "Reset")'
fixture bare-click shell-gamepad/src/main/kotlin/A.kt 'Modifier.clickable { open() }'
fixture raw-corners shell-gamepad/src/main/kotlin/A.kt 'Modifier.clip(RoundedCornerShape(8.dp))'
fixture press-target shell-gamepad/src/main/kotlin/A.kt 'Modifier.heightIn(min = window.minTouchTarget)'
fixture companion-words app/src/main/kotlin/dev/droidtop/app/CompanionA.kt 'CompanionNote("Needs the helper app")'
fixture copy-phrases app/src/main/kotlin/A.kt 'ActionItem(id = "x", title = "Reset", subtitle = "Clears it; the rest stays")'
fixture copy-phrases-res app/src/main/res/values/strings.xml '<string name="x">The file could not be read</string>'

# First-party shared sources use the same rules after the module move.
fixture shared-click vendor/mytop-ui/components/src/commonMain/kotlin/dev/droidtop/shell/gamepad/NewScreen.kt 'Modifier.clickable { open() }'
fixture shared-corners vendor/mytop-ui/gaming-ui/src/main/kotlin/dev/droidtop/shell/gamepad/NewScreen.kt 'Modifier.clip(RoundedCornerShape(8.dp))'
fixture shared-words vendor/mytop-ui/components/src/devicesMain/kotlin/dev/droidtop/NewScreen.kt 'Text("Loading")'
fixture shared-copy vendor/mytop-ui/gaming-ui/android-support/src/main/res/values/strings.xml '<string name="x">The file could not be read</string>'
# A same-named file outside the actual primitive is not exempt.
fixture shared-fake-primitive vendor/mytop-ui/gaming-ui/src/main/kotlin/dev/droidtop/shell/gamepad/PadRow.kt 'Modifier.clickable { open() }'

status=0
for dir in "$tmp"/*/; do
    rule="$(basename "$dir")"
    case "$rule" in
        shared-click|shared-fake-primitive) rule=bare-click ;;
        shared-corners) rule=raw-corners ;;
        shared-words) rule=literal-text ;;
        shared-copy) rule=copy-phrases-res ;;
    esac
    if out="$("$check" --check --all --root "$dir")"; then
        echo "FAIL: rule $rule passed a file that breaks it"; status=1
    elif ! printf '%s\n' "$out" | grep -q "UI rule $rule:"; then
        echo "FAIL: rule $rule did not name itself"; printf '%s\n' "$out"; status=1
    fi
done

# Allowlisted: the notice palette may set error roles in :ui-shared, and TextEntry is the one text field.
fixture allowed ui-shared/src/main/kotlin/A.kt 'val c = MaterialTheme.colorScheme.error'
fixture allowed ui-shared/src/main/kotlin/TextEntry.kt 'BasicTextField(value = v, onValueChange = {})'
fixture allowed runtime-common/src/main/kotlin/ValueFormat.kt 'val s = String.format("%.1f GB", b / 1e9)'
fixture allowed app/src/main/kotlin/dev/droidtop/app/OtherScreen.kt 'Text(stringResource(R.string.x), "Needs the helper app")'
fixture allowed vendor/mytop-ui/components/src/commonMain/kotlin/dev/droidtop/shell/gamepad/PadRow.kt 'Modifier.clickable { open() }'
fixture allowed vendor/mytop-ui/components/src/commonTest/kotlin/Fixture.kt 'Modifier.clickable { open() }; Text("Fake")'
fixture allowed vendor/mytop-ui/gaming-ui/android-support/src/test/kotlin/Fixture.kt 'Text("Fake")'
fixture allowed vendor/mytop-ui/components/src/desktopNativeMain/kotlin/dev/droidtop/components/gallery/Gallery.kt 'Text("Gallery")'
fixture allowed vendor/third-party/src/main/kotlin/Foreign.kt 'Modifier.clickable { open() }; Text("Foreign")'
fixture allowed app/src/screenWalk/kotlin/UiTest.kt 'Text("Test")'
if ! "$check" --check --all --root "$tmp/allowed" >/dev/null; then echo "FAIL: an allowlisted site failed"; status=1; fi

# The exact shared debt ratchet passes a recorded site, but not a duplicate,
# changed literal, another file or a stale entry; --all rejects debt.
shared_path=vendor/mytop-ui/components/src/commonMain/kotlin/dev/droidtop/shell/gamepad/NewScreen.kt
fixture shared-debt "$shared_path" 'Modifier.clickable { open() }'
mkdir -p "$tmp/shared-debt/scripts"
printf 'bare-click\t%s:Modifier.clickable { open() }\n' "$shared_path" > "$tmp/shared-debt/scripts/ui-rules-shared-debt.tsv"
if ! "$check" --check --root "$tmp/shared-debt" >/dev/null; then echo "FAIL: exact shared debt did not match"; status=1; fi
if "$check" --check --all --root "$tmp/shared-debt" >/dev/null; then echo "FAIL: --all ignored recorded debt"; status=1; fi
printf 'Modifier.clickable { open() }\n' >> "$tmp/shared-debt/$shared_path"
if "$check" --check --root "$tmp/shared-debt" >/dev/null; then echo "FAIL: duplicated debt was admitted"; status=1; fi
printf 'Modifier.clickable { changed() }\n' > "$tmp/shared-debt/$shared_path"
if "$check" --check --root "$tmp/shared-debt" >/dev/null; then echo "FAIL: changed source was admitted"; status=1; fi
printf 'val clean = 1\n' > "$tmp/shared-debt/$shared_path"
if "$check" --check --root "$tmp/shared-debt" >/dev/null; then echo "FAIL: resolved debt stayed in the ratchet"; status=1; fi

# A checked-in gitlink without its source is an explicit missing-input failure.
mkdir -p "$tmp/missing-shared"
git -C "$tmp/missing-shared" init --quiet
git -C "$tmp/missing-shared" update-index --add --cacheinfo 160000,059620a33e62f6c1f9cd0b684602a7d26bbfbed5,vendor/mytop-ui
if out="$("$check" --check --root "$tmp/missing-shared")"; then
    echo "FAIL: missing pinned shared checkout passed"; status=1
elif ! printf '%s\n' "$out" | grep -q 'UI rule shared-sources:'; then
    echo "FAIL: missing pinned checkout did not report the cause"; status=1
fi

mkdir -p "$tmp/clean/app"
printf 'val x = 1\n' > "$tmp/clean/app/A.kt"
if ! "$check" --check --all --root "$tmp/clean" >/dev/null; then echo "FAIL: a clean tree failed"; status=1; fi

if [ "$status" = 0 ]; then
    echo "check-ui-rules: every rule fails on its fixture"
else
    echo "check-ui-rules: fixture test failed" >&2
fi
exit "$status"
