# bin/tailwindcss-v4

This directory contains a vendored Tailwind CSS v4 standalone binary (Mach-O arm64, ~76MB).

## git status killed issue

Because the binary is tracked directly in git (not via Git LFS), `git status` must
hash the entire 76MB file during its index refresh phase. On macOS, this can cause
`git status` to hang or be killed (exit code 137 / SIGKILL).

### Workaround

Tell git to skip stat-checking this file:

```sh
git update-index --assume-unchanged bin/tailwindcss-v4
```

### Updating the binary

The `Tailwind CSS` workflow regenerates the stylesheet with the Linux build of the same version. When you update
`tailwindcss-v4`, set `TAILWIND_VERSION` and `TAILWIND_SHA256` in `.github/workflows/tailwind-css.yml` to match; the
release's `sha256sums.txt` lists the hash of `tailwindcss-linux-x64`.

If you set the flag above, undo it while you commit the new binary:

```sh
git update-index --no-assume-unchanged bin/tailwindcss-v4
git add bin/tailwindcss-v4
git commit -m "Update tailwindcss binary"
git update-index --assume-unchanged bin/tailwindcss-v4
```
