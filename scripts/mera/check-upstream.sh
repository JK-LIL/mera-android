#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Mera's original import has its own history. Preview a three-way merge without
# changing HEAD, the index, the worktree, or the recorded integration point.
set -euo pipefail
root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
cd "$root"
base=$(cat scripts/mera/nanomuse-revision)
[[ $base =~ ^[0-9a-f]{40}$ ]] || { echo 'Invalid nanoMuse revision' >&2; exit 2; }
url=https://github.com/nano-muse/nanoMuse.git
tip=$(git ls-remote --exit-code "$url" refs/heads/main | cut -f1)
[[ $tip =~ ^[0-9a-f]{40}$ ]] || { echo 'Missing upstream main' >&2; exit 2; }
if [[ $tip == "$base" ]]; then
    echo "Already integrated nanoMuse main $tip"
    exit 0
fi
git fetch --no-tags --no-write-fetch-head "$url" refs/heads/main:refs/remotes/upstream/main
[[ $(git rev-parse refs/remotes/upstream/main) == "$tip" ]] || {
    echo 'Upstream moved during fetch. Recheck before merging.' >&2; exit 2;
}
git merge-base --is-ancestor "$base" "$tip" || {
    echo 'Missing ancestry or rewritten history. Verify the baseline before merging.' >&2; exit 2;
}
git log --oneline --first-parent "$base..$tip"
git diff --stat "$base" "$tip"
echo 'Preview against HEAD (result tree followed by any conflicts)'
git merge-tree --write-tree --merge-base="$base" HEAD "$tip"
