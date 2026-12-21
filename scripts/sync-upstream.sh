#!/usr/bin/env bash
# Rebase VPN TG's patch layer onto the latest TelegramMessenger/Telegram-Android snapshot.
#
# Usage:
#   scripts/sync-upstream.sh [--push] [--leave-conflicts] [--upstream <owner/repo>] [--branch main] [--base upstream-base]
#
# How the repository is structured:
#   upstream-base  ->  commit with the pristine upstream Telegram Android source snapshot
#   main           ->  upstream-base + patch commits (VPN core, integration, UI, branding, docs)
#
# When upstream publishes a new version this script:
#   1. Reads APP_VERSION_NAME / APP_VERSION_CODE from upstream's default branch.
#   2. If newer than ours, creates a fresh pristine snapshot commit (orphan, like upstream-base).
#   3. Rebases the patch commits (upstream-base..main) onto that snapshot.
#   4. Verifies the patch layer (scripts/verify-patches.py + patches/patch-integrity.json)
#      on the rebased tree. A clean rebase is not enough: a patch lost while resolving
#      conflicts manually (e.g. BuildVars credentials or the SettingsActivity VPN button)
#      produces no git conflict. On failure nothing is pushed; a report is written to
#      sync-patch-check.md and the script exits with code 4.
#   5. With --push: force-pushes the new upstream-base and main (and the sync branch) when the
#      rebase and the integrity check were clean. On conflicts nothing is pushed; a conflict
#      report is written to sync-conflicts.md and the script exits with code 3.
#
# Environment:
#   GH_TOKEN / GITHUB_TOKEN  optional GitHub token for API calls and git push auth.
set -euo pipefail

PUSH=0
LEAVE_CONFLICTS=0
UPSTREAM="${UPSTREAM_REPO:-TelegramMessenger/Telegram-Android}"
BRANCH="${MAIN_BRANCH:-main}"
BASE_REF="${BASE_BRANCH:-upstream-base}"

while [ $# -gt 0 ]; do
  case "$1" in
    --push) PUSH=1 ;;
    --leave-conflicts) LEAVE_CONFLICTS=1 ;;
    --upstream) UPSTREAM="$2"; shift ;;
    --branch) BRANCH="$2"; shift ;;
    --base) BASE_REF="$2"; shift ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

TOKEN="${GH_TOKEN:-${GITHUB_TOKEN:-}}"
API="https://api.github.com"
OUT="${GITHUB_OUTPUT:-/dev/null}"

say() { echo "[sync-upstream] $*"; }
set_out() { echo "$1=$2" >> "$OUT"; }

api_get() {
  if [ -n "$TOKEN" ]; then
    curl -fsSL -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" "$1"
  else
    curl -fsSL -H "Accept: application/vnd.github+json" "$1"
  fi
}

# ── 1. Find upstream's latest version on its default branch ────────────────────────────────
say "Querying $UPSTREAM ..."
NEW_SHA=$(api_get "$API/repos/$UPSTREAM/commits/master" | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha"])')
say "Upstream master: $NEW_SHA"

RAW_PROPS="https://raw.githubusercontent.com/$UPSTREAM/$NEW_SHA/gradle.properties"
NEW_PROPS=$(curl -fsSL "$RAW_PROPS" || true)
if [ -z "$NEW_PROPS" ]; then
  say "Could not read upstream gradle.properties via raw.githubusercontent.com"
  exit 1
fi
NEW_VERSION=$(printf '%s\n' "$NEW_PROPS" | grep -E '^APP_VERSION_NAME=' | head -1 | cut -d= -f2 | tr -d '\r')
NEW_CODE=$(printf '%s\n' "$NEW_PROPS" | grep -E '^APP_VERSION_CODE=' | head -1 | cut -d= -f2 | tr -d '\r')
LOCAL_VERSION=$(grep -E '^APP_VERSION_NAME=' gradle.properties | head -1 | cut -d= -f2 | tr -d '\r')
LOCAL_CODE=$(grep -E '^APP_VERSION_CODE=' gradle.properties | head -1 | cut -d= -f2 | tr -d '\r')

say "Local Telegram base: $LOCAL_VERSION ($LOCAL_CODE); upstream: $NEW_VERSION ($NEW_CODE)"
if [ -z "$NEW_VERSION" ] || [ -z "$NEW_CODE" ]; then
  say "Could not parse upstream version"
  exit 1
fi
if [ "$NEW_CODE" -le "$LOCAL_CODE" ] 2>/dev/null; then
  say "Already up to date with upstream (no snapshot update needed)."
  set_out "status" "up-to-date"
  set_out "conflict" "false"
  set_out "pushed" "false"
  exit 0
fi

SYNC_BRANCH="sync/upstream-$NEW_VERSION"
CONFLICT_FILE="sync-conflicts.md"
CHECK_FILE="sync-patch-check.md"
TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT

set_out "new_version" "$NEW_VERSION"
set_out "new_code" "$NEW_CODE"
set_out "status" "updating"

# ── 2. Build a pristine upstream snapshot commit (orphan) ─────────────────────────────────
say "Downloading upstream archive $NEW_SHA ..."
TARBALL="$TMP_DIR/upstream.tar.gz"
curl -fsSL -o "$TARBALL" "https://codeload.github.com/$UPSTREAM/tar.gz/$NEW_SHA"
mkdir -p "$TMP_DIR/src"
tar -xzf "$TARBALL" -C "$TMP_DIR/src" --strip-components=1

# Resolve a branch name to a commit, accepting the local branch (present in a normal
# clone) or the remote-tracking branch (the only one actions/checkout fetches for
# non-current branches).
resolve_ref() {
  local name="$1"
  if git rev-parse --verify -q "$name" >/dev/null 2>&1; then
    git rev-parse "$name"
  elif git rev-parse --verify -q "origin/$name" >/dev/null 2>&1; then
    git rev-parse "origin/$name"
  else
    return 1
  fi
}

OLD_BASE=$(resolve_ref "$BASE_REF") || { say "Base ref '$BASE_REF' not found (expected branch '$BASE_REF' on origin)"; exit 1; }
BRANCH_REV=$(resolve_ref "$BRANCH") || { say "Branch '$BRANCH' not found"; exit 1; }
say "Current base $BASE_REF = $OLD_BASE (main = $BRANCH_REV)"

# The whole rebase depends on upstream-base being the pristine snapshot that main was
# built on. If the two drifted apart, replaying OLD_BASE..main would silently produce
# nonsense; stop with a report instead of pushing a broken baseline.
if ! git merge-base --is-ancestor "$OLD_BASE" "$BRANCH_REV"; then
  {
    echo "# VPN TG patch-layer integrity check failed"
    echo
    echo "\`$BASE_REF\` ($OLD_BASE) is **not an ancestor** of \`$BRANCH\` ($BRANCH_REV),"
    echo "so the patch layer cannot be rebased. **Nothing was pushed.**"
    echo
    echo "- Upstream version: **$NEW_VERSION** (APP_VERSION_CODE $NEW_CODE)"
    echo "- Expected base: \`$OLD_BASE\`"
    echo
    echo "Point \`$BASE_REF\` at the pristine upstream snapshot commit that \`$BRANCH\`"
    echo "was built on (or rebuild \`$BRANCH\` from that snapshot), then re-run the workflow."
  } > "$CHECK_FILE"
  say "ERROR: base '$BASE_REF' is not an ancestor of '$BRANCH' (report: $CHECK_FILE)"
  set_out "status" "base-mismatch"
  set_out "conflict" "false"
  set_out "pushed" "false"
  set_out "patch_check" "failed"
  exit 4
fi

git checkout -q --orphan "upstream-new-base-$$"
git rm -rq --cached . >/dev/null 2>&1 || true
find . -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
cp -a "$TMP_DIR/src/." .

# Stage the upstream files first, then restore gitlinks (submodule entries, mode 160000)
# exactly as in upstream's tree so `git add -A` cannot drop them (the dirs are empty).
git add -A
api_get "$API/repos/$UPSTREAM/git/trees/$NEW_SHA?recursive=1" > "$TMP_DIR/tree.json"
python3 - "$TMP_DIR/tree.json" <<'PY'
import json, subprocess, sys
tree = json.load(open(sys.argv[1], encoding="utf-8"))["tree"]
for e in tree:
    if e.get("mode") == "160000":
        subprocess.run(
            ["git", "update-index", "--add", "--cacheinfo",
             f"160000,{e['sha']},{e['path']}"], check=True)
        print("gitlink", e["path"])
PY
git commit -q -m "Upstream Telegram Android $NEW_VERSION ($NEW_CODE) snapshot

Imported from $UPSTREAM commit $NEW_SHA (APP_VERSION_NAME $NEW_VERSION, APP_VERSION_CODE $NEW_CODE)."
NEW_BASE=$(git rev-parse HEAD)
say "New upstream snapshot commit: $NEW_BASE"

# ── 3. Replay our patch layer onto the new snapshot ────────────────────────────────────────
git checkout -q -B "$SYNC_BRANCH" "$BRANCH_REV"
say "Rebasing $BRANCH patch commits onto $NEW_VERSION ..."
if ! GIT_EDITOR=true git rebase --onto "$NEW_BASE" "$OLD_BASE" > "$TMP_DIR/rebase.log" 2>&1; then
  CONFLICTS=$(git diff --name-only --diff-filter=U || true)
  if [ "$LEAVE_CONFLICTS" != "1" ]; then
    git rebase --abort >/dev/null 2>&1 || true
  fi
  {
    echo "# Upstream Telegram $NEW_VERSION ($NEW_CODE) needs a manual rebase"
    echo
    echo "The automatic rebase of the VPN TG patch layer onto \`$UPSTREAM@$NEW_SHA\` hit conflicts, so **nothing was pushed**."
    echo
    echo "- Upstream version: **$NEW_VERSION** (APP_VERSION_CODE $NEW_CODE)"
    echo "- Previous base: \`$OLD_BASE\`"
    echo "- Sync branch: \`$SYNC_BRANCH\`"
    echo
    echo "## Conflicting files"
    echo
    if [ -n "$CONFLICTS" ]; then
      printf '%s\n' "$CONFLICTS" | sed 's/^/- `&`/'
    else
      echo "(could not list files — see the rebase log below)"
    fi
    echo
    echo "## Rebase log (tail)"
    echo
    echo '```'
    tail -n 40 "$TMP_DIR/rebase.log" || true
    echo '```'
    echo
    echo "## How to resolve locally"
    echo
    echo '```bash'
    echo "git fetch origin"
    echo "git checkout main && git pull --ff-only"
    echo "bash scripts/sync-upstream.sh --leave-conflicts   # snapshot + rebase, stops at conflicts"
    echo "# resolve the files above, then: git add <files> && git rebase --continue (repeat)"
    echo "# when the rebase completes, verify that no VPN TG patch was lost:"
    echo "python3 scripts/verify-patches.py --report sync-patch-check.md"
    echo "# only if that passes, publish the rebased base and main (see"
    echo "# patches/patch-integrity.json for the markers that must survive):"
    echo "git push --force --atomic origin \\"
    echo "  $NEW_BASE:refs/heads/$BASE_REF HEAD:refs/heads/$BRANCH HEAD:refs/heads/$SYNC_BRANCH"
    echo '```'
    echo
    echo "Most conflicts are usually in files the patch layer also edits — e.g. \`gradle.properties\`,"
    echo "\`TMessagesProj/build.gradle\`, \`ApplicationLoader.java\`, \`SettingsActivity.java\` or"
    echo "\`TMessagesProj_AppStandalone/build.gradle\`. Keep upstream's version values and re-apply the"
    echo "VPN TG lines around them."
  } > "$CONFLICT_FILE"
  if [ "$LEAVE_CONFLICTS" = "1" ]; then
    say "Rebase produced conflicts — left in progress on '$SYNC_BRANCH' (resolve, then git rebase --continue)."
  else
    say "Rebase produced conflicts — rebase aborted, report written to $CONFLICT_FILE (not pushed)."
  fi
  set_out "status" "conflict"
  set_out "conflict" "true"
  set_out "pushed" "false"
  set_out "sync_branch" "$SYNC_BRANCH"
  exit 3
fi

say "Rebase finished cleanly."
set_out "status" "rebased"
set_out "conflict" "false"

# ── 4. Verify that no VPN TG patch was silently dropped ──────────────────────────────────
rm -f "$CHECK_FILE"
if [ ! -f scripts/verify-patches.py ]; then
  {
    echo "# VPN TG patch-layer integrity check failed"
    echo
    echo "\`scripts/verify-patches.py\` is missing from the rebased tree — the integrity"
    echo "check itself was dropped. **Nothing was pushed.**"
    echo
    echo "- Upstream version: **$NEW_VERSION** (APP_VERSION_CODE $NEW_CODE)"
    echo "- Sync branch: \`$SYNC_BRANCH\`"
    echo
    echo "See \`patches/patch-integrity.json\` for the expected patch markers."
  } > "$CHECK_FILE"
  PATCH_OK=0
elif python3 scripts/verify-patches.py --report "$CHECK_FILE"; then
  PATCH_OK=1
else
  {
    echo
    echo "---"
    echo
    echo "Rebase context: upstream **$NEW_VERSION** ($NEW_CODE), previous base \`$OLD_BASE\`,"
    echo "sync branch \`$SYNC_BRANCH\`. No branch was pushed."
  } >> "$CHECK_FILE"
  PATCH_OK=0
fi
if [ "$PATCH_OK" != "1" ]; then
  say "Patch-integrity check failed — nothing pushed, report written to $CHECK_FILE"
  set_out "status" "patch-check-failed"
  set_out "pushed" "false"
  set_out "patch_check" "failed"
  set_out "sync_branch" "$SYNC_BRANCH"
  exit 4
fi
set_out "patch_check" "ok"
say "Patch layer verified intact."

if [ "$PUSH" != "1" ]; then
  say "Dry run (no --push): leaving '$SYNC_BRANCH' local. Push with --push to update $BASE_REF and $BRANCH."
  set_out "pushed" "false"
  exit 0
fi

# ── 5. Publish the new base + rebased main atomically ──────────────────────────────────────
say "Pushing $BASE_REF and $BRANCH (force, patch-layer rebase) ..."
git push --force --atomic origin \
  "$NEW_BASE:refs/heads/$BASE_REF" \
  "$SYNC_BRANCH:refs/heads/$SYNC_BRANCH" \
  "$SYNC_BRANCH:refs/heads/$BRANCH"
say "Pushed. main is now based on Telegram $NEW_VERSION ($NEW_CODE)."
set_out "pushed" "true"
set_out "sync_branch" "$SYNC_BRANCH"
