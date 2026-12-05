#!/usr/bin/env bash
# 正式发布日一键脚本：出 1.0.0 包 → 建 v1.0.0 Release → 清掉旧的 Release 与 tag。
#
# 为什么要单独一个脚本：正式发布要把 GitHub 上「只有 1.0.0 的痕迹」，
# 但删除是不可逆的，而且顺序错了会让用户点更新时 404。所以固定成：
#   1) 先出包（此时对外还是旧版本，不影响任何人）
#   2) 再建 v1.0.0 Release 并上传附件（latest 立刻指向它）
#   3) 最后才删旧 Release（顺序反了就会出现空窗期）
#
# 用法：
#   tools/launch.sh --dry-run     # 只打印将要做什么，不构建、不删任何东西
#   tools/launch.sh               # 真正执行，删 Release 前会要求输入 yes
#   tools/launch.sh --yes         # 跳过确认（确定无误时再用）
#
# 前提：release/notes-1.0.0.md 已写好（会作为 Release 正文）。

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

VERSION_NAME="1.0.0"
VERSION_CODE="20000"
NOTES="release/notes-${VERSION_NAME}.md"
APK="release/puyuan-${VERSION_NAME}.apk"
DRY_RUN=0
ASSUME_YES=0

for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=1 ;;
    --yes) ASSUME_YES=1 ;;
    *) echo "未知参数：$arg" >&2; exit 1 ;;
  esac
done

say() { printf '\n=== %s ===\n' "$1"; }

# ---------- 0. 前置检查 ----------
if [[ ! -f "$NOTES" ]]; then
  echo "缺少更新说明：$NOTES" >&2
  echo "正式发布前先把它写好，它会作为 GitHub Release 正文。" >&2
  exit 1
fi
if ! command -v gh >/dev/null 2>&1; then
  echo "找不到 gh（GitHub CLI），无法建/删 Release。" >&2
  exit 1
fi
if ! gh auth status >/dev/null 2>&1; then
  echo "gh 未登录，先跑 gh auth login" >&2
  exit 1
fi

REPO=$(gh repo view --json nameWithOwner -q .nameWithOwner)

say "计划"
echo "版本：$VERSION_NAME（versionCode $VERSION_CODE）"
echo "仓库：$REPO"
echo "步骤：出包 → 建 v$VERSION_NAME Release → 删除除 v$VERSION_NAME 之外的所有 Release 与 tag"

if (( DRY_RUN )); then
  say "将要删除的 Release（dry-run，不会真删）"
  gh release list --limit 100 --json tagName,isLatest \
    --jq '.[] | "\(.tagName)\(if .isLatest then "  (current latest)" else "" end)"' \
    | grep -v "^v${VERSION_NAME}\b" || echo "（没有其他 Release）"
  echo
  echo "（dry-run）到此为止，没有构建、没有删除。"
  exit 0
fi

# ---------- 1. 出包 ----------
say "1/3 出包"
bash tools/release.sh "$VERSION_NAME" --code "$VERSION_CODE"

if [[ ! -f "$APK" ]]; then
  echo "没找到包：$APK" >&2
  exit 1
fi
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
SIZE=$(stat -c %s "$APK")
echo "包：$APK（$SIZE 字节 / $SHA）"

# ---------- 2. 建新 Release（必须先于删除） ----------
say "2/3 建 v$VERSION_NAME Release"
if gh release view "v$VERSION_NAME" --repo "$REPO" >/dev/null 2>&1; then
  echo "v$VERSION_NAME 已存在，跳过创建，仅补传附件。"
  gh release upload "v$VERSION_NAME" "$APK" --clobber --repo "$REPO"
else
  gh release create "v$VERSION_NAME" "$APK" \
    --repo "$REPO" \
    --title "普院生活 $VERSION_NAME" \
    --notes-file "$NOTES" \
    --latest
fi

# ---------- 3. 删旧 Release ----------
say "3/3 清理旧 Release"
mapfile -t OLD_TAGS < <(gh release list --limit 100 --json tagName --jq '.[].tagName' \
  | grep -v "^v${VERSION_NAME}$" || true)

if (( ${#OLD_TAGS[@]} == 0 )); then
  echo "没有需要删除的旧 Release。"
else
  echo "将删除以下 ${#OLD_TAGS[@]} 个 Release（含 tag）："
  printf '  - %s\n' "${OLD_TAGS[@]}"
  if (( ! ASSUME_YES )); then
    printf '确认删除？输入 yes 继续：'
    read -r answer
    [[ "$answer" == "yes" ]] || { echo "已取消，什么都没删。"; exit 1; }
  fi
  for tag in "${OLD_TAGS[@]}"; do
    echo "删除 $tag …"
    gh release delete "$tag" --yes --cleanup-tag --repo "$REPO"
  done
fi

say "完成"
gh release list --limit 10 --repo "$REPO"
echo
echo "包：$APK"
echo "SHA256：$SHA"
echo "别忘了：把 $APK 传到夸克网盘「普院生活、」文件夹，并确认最新版指向 v$VERSION_NAME。"
