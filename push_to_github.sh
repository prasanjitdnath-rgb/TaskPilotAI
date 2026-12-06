#!/usr/bin/env bash
# Usage: ./push_to_github.sh <repo-name> [public|private]
# Needs git, and either the GitHub CLI (gh, already logged in) or an empty repo you created on github.com.
set -e
REPO="${1:-TaskPilotAI}"; VIS="${2:-private}"
[ -d .git ] || git init -b main
git add -A
git commit -m "TaskPilot AI: macro recorder, image click, scheduler, AI" || true
if command -v gh >/dev/null 2>&1; then
  gh repo create "$REPO" --"$VIS" --source=. --remote=origin --push
else
  echo "gh not found. Create an EMPTY repo on github.com, then run:"
  echo "  git remote add origin https://github.com/<your-username>/$REPO.git"
  echo "  git push -u origin main"
  exit 0
fi
echo "Pushed. Open the repo's Actions tab: the APK appears as an artifact in ~5 minutes."
echo "For a downloadable Release: git tag v1.0.0 && git push origin v1.0.0"
