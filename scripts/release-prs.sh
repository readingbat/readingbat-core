#!/usr/bin/env bash
# Lists the pull requests merged since the last release, and fails unless every change in them came from the
# maintainer. `make release-check` runs it, and `make release` shows its list again just before it asks.
#
# Usage: scripts/release-prs.sh <maven-metadata.xml URL> <release commit> <pull request branches>
#          [accepted pull requests]
#
# The last release is the version Maven Central lists as released, since only the maintainer's keychain can publish
# there. Its tag must be an annotated tag of that name signed by an allowed key, as `make release-tag` makes them, and
# point at the same commit here and on GitHub; 3.7.0, the last release before tags were signed, may be a lightweight
# one. Each commit on the release commit's first-parent history since then must be the squash or merge commit of a pull
# request GitHub lists as merged into one of the pull request branches, given space-separated: "develop master", since
# pull requests go to develop, a hotfix/ branch's goes to master, and master took every pull request before develop
# existed (see Branches in AGENTS.md). It must also hold that pull request's changes and nothing else: merging its
# parent with the pull request's head gives its tree. Every commit in the pull request, as git counts them from that
# head, must be one of the kinds below. The one exception is the pull request whose merge brings the last release into
# the release commit's history: it skips the commits that release holds, since the release's tag is verified above and
# merging the whole release adds only what was published. That is what lets a merge of master into develop through,
# once master's hotfix is released. Until then the hotfix's commits, which GitHub signed when it squash-merged them, are
# new, so the merge's pull request fails until the fourth argument names it. So does a pull request that brings only
# part of the last release, such as a hotfix without the later one that reverted it, which would publish a change no
# release holds. A failing pull request lists each unsigned commit with its author, and with the pull request whose
# merge made it, if GitHub names one.
#   - signed by a key in git's gpg.ssh.allowedSignersFile, which lives outside the repo, so a pull request can't add a
#     key to it. GitHub signs its squash merges, and any commit made through its API, with its own key, so a "Verified"
#     badge can't tell the maintainer's commits from a stolen token's.
#   - GitHub's merge of its base branch into the pull request ("Update branch"): one parent is already in the release
#     commit's history, and merging the two parents again gives the same tree, so the merge adds nothing of its own.
#   - Dependabot's, in a pull request Dependabot opened. These can't carry the maintainer's signature, so they are
#     listed with a summary of their changes, to be read before answering the release's prompt. A stolen token can't
#     open a pull request as Dependabot, but it can push a commit that names Dependabot as its author to one.
# A pull request named in the fourth argument passes whatever its commits are: one the maintainer has read, such as a
# contributor's, or one merged before signing began. It is listed as accepted, and must still hold only its changes.
#
# Signatures are checked with ssh-keygen, whatever gpg.ssh.program signs with.
set -u

usage="usage: release-prs.sh <maven-metadata.xml URL> <release commit> <pull request branches> [accepted pull requests]"
metadata_url=${1:?$usage}
head=${2:?$usage}
branches=${3:?$usage}
accepted=" $(echo "${4:-}" | tr ',' ' ') "
dependabot="49699333+dependabot[bot]@users.noreply.github.com"
# The last release tagged before release tags were signed
last_lightweight_tag=3.7.0
nl=$'\n'

fail() {
  echo "ERROR: $*" >&2
  exit 1
}

# gh's stderr, shown only when a call fails, since gh prints hints there on success
errors=$(mktemp)
trap 'rm -f "$errors"' EXIT

signers=$(git config --get gpg.ssh.allowedSignersFile) \
  || fail "git has no gpg.ssh.allowedSignersFile, the keys whose commits a release takes; see Signed commits in AGENTS.md"
# git reads a leading ~/ in the setting as the home directory
[ "${signers#\~/}" = "$signers" ] || signers=$HOME/${signers#\~/}
[ -s "$signers" ] || fail "the allowed signers file, $signers, is missing or empty; see Signed commits in AGENTS.md"
# git's settings for checking a signature against the allowed signers file. Only an SSH signature counts, so the GPG and
# X.509 verifiers are off: %G? and verify-tag also accept a good GPG signature by any trusted key in the keyring.
verify=(-c gpg.ssh.program=ssh-keygen -c "gpg.ssh.allowedSignersFile=$signers" -c gpg.program=false
  -c gpg.openpgp.program=false -c gpg.x509.program=false)

released=$(curl -fsS "$metadata_url" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p')
[ -n "$released" ] || fail "could not read the last release from $metadata_url"
base=$(git rev-parse -q --verify "refs/tags/$released^{commit}") \
  || fail "the last release, $released, has no tag in this checkout; check which commit GitHub's tag names before fetching it"
if [ "$(git cat-file -t "refs/tags/$released")" = tag ]; then
  # The name inside the tag must be the release's, so an older release's signed tag can't stand in for it
  [ "$(git cat-file tag "refs/tags/$released" | sed -n 's/^tag //p' | head -n 1)" = "$released" ] \
    || fail "the tag $released holds another release's tag"
  if ! git cat-file tag "refs/tags/$released" | grep -q '^-----BEGIN SSH SIGNATURE-----' \
    || ! git "${verify[@]}" verify-tag "refs/tags/$released" >/dev/null 2>&1; then
    fail "the tag $released isn't signed by a key in $signers"
  fi
elif [ "$released" != "$last_lightweight_tag" ]; then
  fail "the tag $released isn't signed; every release after $last_lightweight_tag signs its tag"
fi
# ls-remote lists an annotated tag's commit after the tag, as <tag>^{}, so the last line is the commit either way
remote=$(git ls-remote origin "refs/tags/$released" "refs/tags/$released^{}" | awk 'END { print $1 }')
[ "$remote" = "$base" ] \
  || fail "the tag $released is ${remote:-missing} on GitHub but $base here; find out who moved it before releasing"
git merge-base --is-ancestor "$base" "$head" \
  || fail "the last release, $released, is not in the history of $(git rev-parse --short "$head")"

# A commit with an SSH signature by a key in the allowed signers file
signed() {
  git cat-file commit "$1" | grep -q '^gpgsig -----BEGIN SSH SIGNATURE-----' || return 1
  [ "$(git "${verify[@]}" log -1 --format=%G? "$1")" = G ]
}

# A merge of a commit already in the release commit's history that adds nothing of its own, as GitHub's "Update branch"
# makes
branch_merge() {
  local p1 p2 more
  read -r _ p1 p2 more <<<"$(git rev-list --parents -n 1 "$1")"
  [ -n "$p2" ] && [ -z "$more" ] || return 1
  git merge-base --is-ancestor "$p2" "$head" || git merge-base --is-ancestor "$p1" "$head" || return 1
  [ "$(git merge-tree --write-tree "$p1" "$p2" 2>/dev/null | head -n 1)" = "$(git rev-parse "$1^{tree}")" ]
}

list=""
problems=""
hints=""
prs=0
for c in $(git rev-list --first-parent --reverse "$base..$head"); do
  short=$(git rev-parse --short "$c")
  subject=$(git log -1 --format=%s "$c")
  # The fields are joined by the unit separator, which, unlike a tab, read never merges, so an empty one can't shift
  # the rest; an unmerged pull request's merged_at reads "unmerged"
  if ! pr=$(gh api "repos/{owner}/{repo}/commits/$c/pulls" 2>"$errors" --jq "map(select(.merge_commit_sha == \"$c\"))[0]
      // empty | [.number, .user.login, .head.sha, .base.ref, (.merged_at // \"unmerged\"), .title]
      | map(tostring) | join(\"\u001f\")"); then
    grep -q 'No commit found' "$errors" || {
      cat "$errors" >&2
      fail "could not read the pull request of $short from GitHub; is gh logged in?"
    }
    problems="$problems  $short $subject: not on GitHub, so no pull request made it$nl"
    continue
  fi
  if [ -z "$pr" ]; then
    problems="$problems  $short $subject: no merged pull request made this commit$nl"
    continue
  fi
  IFS=$'\x1f' read -r number author pr_head base_ref merged title <<<"$pr"
  prs=$((prs + 1))

  verdict=signed
  why=""
  unsigned=""
  # Whether it brings commits the last release holds, or other branches' merged pull requests it doesn't
  partial=""
  unreleased=""
  read -r _ parent second more <<<"$(git rev-list --parents -n 1 "$c")"
  git fetch -q origin "refs/pull/$number/head" || fail "could not fetch the commits of pull request #$number"
  if [ "$merged" = unmerged ] || ! case " $branches " in *" $base_ref "*) true ;; *) false ;; esac; then
    verdict=altered
    why="GitHub doesn't list it as merged into ${branches// / or }"
  elif [ "$(git rev-parse FETCH_HEAD)" != "$pr_head" ]; then
    verdict=altered
    why="its head on GitHub isn't the commit GitHub's API names"
  elif [ -n "$more" ] || { [ -n "$second" ] && [ "$second" != "$pr_head" ]; } \
    || [ "$(git merge-tree --write-tree "$parent" "$pr_head" 2>/dev/null | head -n 1)" != "$(git rev-parse "$c^{tree}")" ]; then
    verdict=altered
    why="$short holds more than its changes"
  else
    # Only the pull request whose merge brings the whole last release skips the commits it holds
    whole=""
    git merge-base --is-ancestor "$base" "$c" && whole=$base
    for sha in $(git rev-list "$pr_head" --not "$parent" ${whole:+"$whole"}); do
      if signed "$sha" || branch_merge "$sha"; then continue; fi
      if [ "$author" = "dependabot[bot]" ] && [ "$(git log -1 --format=%ae "$sha")" = "$dependabot" ]; then
        [ "$verdict" = unsigned ] || verdict=dependabot
        continue
      fi
      verdict=unsigned
      # The subject of GitHub's squash merge names its pull request, and the author is the pull request's
      line=$(git log -1 --format='%h %s, by %an' "$sha")
      merge=$(gh api "repos/{owner}/{repo}/commits/$sha/pulls" --jq "map(select(.merge_commit_sha == \"$sha\"))[0]
          // empty | [.number, .base.ref] | map(tostring) | join(\" \")" 2>/dev/null) || merge=""
      [ -z "$merge" ] || line="$line: #${merge% *}'s merge into ${merge#* }"
      if git merge-base --is-ancestor "$sha" "$base"; then
        line="$line, which $released holds"
        partial=1
      elif [ -n "$merge" ]; then
        line="$line, which $released doesn't hold"
        case "$unreleased " in *" ${merge#* } "*) ;; *) unreleased="$unreleased ${merge#* }" ;; esac
      fi
      unsigned="$unsigned$nl    unsigned $line"
    done
    case $accepted in *" $number "*) [ "$verdict" = signed ] || verdict=accepted ;; esac
  fi

  case $verdict in
    signed) note="signed" ;;
    dependabot) note="Dependabot's: read its changes" ;;
    accepted) note="accepted by RELEASE_ACCEPT_PRS" ;;
    unsigned)
      note="NOT CONFIRMED"
      problems="$problems  #$number $title:$unsigned$nl"
      if [ -n "$unreleased" ]; then
        into=${unreleased# }
        hints="$hints#$number brings pull requests merged into ${into// / and } that $released doesn't hold, such as an"
        hints="$hints unreleased hotfix: accept it only once you have read their changes"
        hints="$hints (see Hotfixes in AGENTS.md).$nl"
      fi
      if [ -n "$partial" ]; then
        hints="$hints#$number brings commits $released holds without bringing $released itself, so they count as new:"
        hints="$hints a pull request that brings part of a release can bring back a change a later one reverted.$nl"
      fi
      ;;
    *)
      note="NOT CONFIRMED"
      problems="$problems  #$number $title: $why$nl"
      ;;
  esac
  list="$list$(printf '  #%-5s %s (%s): %s' "$number" "$title" "$author" "$note")$nl"
  if [ "$verdict" = dependabot ]; then
    changes=$(git diff --stat=110 "$parent" "$c")
    list="$list    ${changes//$nl/$nl    }$nl"
  fi
done

stat=$(git diff --shortstat "$base" "$head")
echo "Pull requests merged since $released, the last release: $prs"
printf '%s' "${list:-  none$nl}"
echo "Changes:${stat:- none}"
echo "Read them in full with: git diff $released..$(git rev-parse --short "$head")"
if [ -n "$problems" ]; then
  {
    echo "ERROR: these changes can't be traced to a key in $signers:"
    printf '%s' "$problems"
    echo "Sign unsigned commits, or accept each pull request once you have read it: make release RELEASE_ACCEPT_PRS=\"<numbers>\"."
    echo "Accepting one passes its unsigned commits, never a merged commit that holds more than its changes."
    printf '%s' "$hints"
  } >&2
  exit 1
fi
