#!/usr/bin/env bash
# 发版脚本：改版本号 → 出包 → 算哈希 → 生成更新清单。
#
# 用法：
#   tools/release.sh 1.0.1              # 出 1.0.1 的包，产出 release/puyuan-1.0.1.apk + version.json
#   tools/release.sh 1.0.1 --github     # 上面这些做完，再用 gh 传 GitHub Release
#   tools/release.sh                    # 不改版本号，用当前 build.gradle.kts 里的版本重出一次
#
# 版本号规则：versionCode = 主×10000 + 次×100 + 修订。1.0.0→10000，1.0.1→10001，1.2.3→10203。
# 这个数字必须严格递增，否则 Android 拒绝覆盖安装，用户只能卸载重装、数据全丢。

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

GRADLE_FILE="app/build.gradle.kts"
APK_SRC="app/build/outputs/apk/release/app-release.apk"
OUT_DIR="release"
UPLOAD_GITHUB=0
NEW_VERSION=""
NEW_CODE_OVERRIDE=""
DRY_RUN=0

# 参数：
#   1.2.3               位置参数，版本名
#   --code 20000        单独指定 versionCode（版本名与版本码解耦时用）
#   --github            出包后传 GitHub Release
#   --dry-run           只打印将要做什么，不改文件、不构建
while [[ $# -gt 0 ]]; do
  case "$1" in
    --github) UPLOAD_GITHUB=1; shift ;;
    --dry-run) DRY_RUN=1; shift ;;
    --code)
      if [[ -z "${2:-}" ]]; then echo "--code 后面要跟数字，例如 --code 20000" >&2; exit 1; fi
      NEW_CODE_OVERRIDE="$2"; shift 2 ;;
    --code=*) NEW_CODE_OVERRIDE="${1#*=}"; shift ;;
    *) NEW_VERSION="$1"; shift ;;
  esac
done

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Microsoft/jdk-17.0.21.102-hotspot}"
export ANDROID_HOME="${ANDROID_HOME:-/d/android-sdk}"

# ---------- 1. 改版本号 ----------
if [[ -n "$NEW_VERSION" ]]; then
  if ! [[ "$NEW_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "版本号要写成 x.y.z，例如 1.0.1" >&2
    exit 1
  fi
  IFS='.' read -r MAJOR MINOR PATCH <<< "$NEW_VERSION"

  # 默认按「主×10000 + 次×100 + 修订」推导；用 --code 时以指定值为准。
  # 场景：对外想叫 1.0.0，但机器上已经装过 1.0.11（10011），
  # 这时必须让 versionCode 继续往上走，否则 Android 拒绝覆盖安装。
  if [[ -n "$NEW_CODE_OVERRIDE" ]]; then
    if ! [[ "$NEW_CODE_OVERRIDE" =~ ^[0-9]+$ ]]; then
      echo "--code 必须是纯数字，收到：$NEW_CODE_OVERRIDE" >&2
      exit 1
    fi
    NEW_CODE="$NEW_CODE_OVERRIDE"
  else
    NEW_CODE=$(( MAJOR * 10000 + MINOR * 100 + PATCH ))
  fi

  OLD_CODE=$(grep -oP 'versionCode = \K[0-9]+' "$GRADLE_FILE" | head -1)
  if (( NEW_CODE <= OLD_CODE )); then
    echo "versionCode 必须递增：当前 $OLD_CODE，新版本 $NEW_VERSION 算出 $NEW_CODE" >&2
    echo "如果只是想换 versionName（例如对外叫 1.0.0），用 --code 显式指定一个更大的值：" >&2
    echo "  tools/release.sh $NEW_VERSION --code $(( OLD_CODE + 100 ))" >&2
    exit 1
  fi

  if (( DRY_RUN )); then
    echo "（dry-run）versionName：$(grep -oP 'versionName = \"\K[^\"]+' "$GRADLE_FILE" | head -1) → $NEW_VERSION"
    echo "（dry-run）versionCode：$OLD_CODE → $NEW_CODE"
    echo "（dry-run）未修改任何文件，也未构建。"
    exit 0
  fi

  sed -i "s/^\(\s*\)versionCode = [0-9]\+/\1versionCode = $NEW_CODE/" "$GRADLE_FILE"
  sed -i "s/^\(\s*\)versionName = \"[^\"]*\"/\1versionName = \"$NEW_VERSION\"/" "$GRADLE_FILE"
  echo "版本号已更新：$NEW_VERSION（versionCode $NEW_CODE）"
fi

VERSION_NAME=$(grep -oP 'versionName = "\K[^"]+' "$GRADLE_FILE" | head -1)
VERSION_CODE=$(grep -oP 'versionCode = \K[0-9]+' "$GRADLE_FILE" | head -1)
echo "正在构建 $VERSION_NAME（$VERSION_CODE）…"

# ---------- 2. 出包 ----------
./gradlew.bat :app:assembleRelease --no-daemon --console=plain

if [[ ! -f "$APK_SRC" ]]; then
  echo "没找到 release 包：$APK_SRC" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
APK_NAME="puyuan-${VERSION_NAME}.apk"
APK_OUT="$OUT_DIR/$APK_NAME"
cp "$APK_SRC" "$APK_OUT"

# ---------- 3. 算哈希 ----------
SIZE=$(stat -c %s "$APK_OUT")
SHA=$(sha256sum "$APK_OUT" | cut -d' ' -f1)

echo
echo "包体：$APK_OUT"
echo "大小：$SIZE 字节"
echo "SHA256：$SHA"

# ---------- 4. 生成更新清单 ----------
NOTES_FILE="$OUT_DIR/notes-${VERSION_NAME}.md"
if [[ ! -f "$NOTES_FILE" ]]; then
  printf '%s\n' "- 版本 $VERSION_NAME" > "$NOTES_FILE"
  echo "（已生成空的更新说明 $NOTES_FILE，发版前把它改成这个版本实际改了什么）"
fi
NOTES_JSON=$(python -c "import json,sys;print(json.dumps(open(sys.argv[1],encoding='utf-8').read().strip(),ensure_ascii=False))" "$NOTES_FILE")

# 清单里的 apkUrl 用相对路径还是绝对地址取决于你放哪：
# - 放 GitHub Release：填 assets 的下载地址（脚本 --github 会打印）
# - 放对象存储/静态站：填完整 https 地址
APK_URL="${PUYUAN_APK_URL:-$APK_NAME}"

cat > "$OUT_DIR/version.json" <<JSON
{
  "versionName": "$VERSION_NAME",
  "versionCode": $VERSION_CODE,
  "minSupportedVersionCode": ${PUYUAN_MIN_SUPPORTED:-0},
  "apkUrl": "$APK_URL",
  "sha256": "$SHA",
  "size": $SIZE,
  "pageUrl": "${PUYUAN_PAGE_URL:-}",
  "notes": $NOTES_JSON
}
JSON

echo "清单：$OUT_DIR/version.json"
cat "$OUT_DIR/version.json"
echo

# ---------- 5. 可选：传 GitHub Release ----------
if (( UPLOAD_GITHUB )); then
  if ! command -v gh >/dev/null 2>&1; then
    echo "没装 gh（GitHub CLI），跳过上传。装好后重跑：tools/release.sh $VERSION_NAME --github" >&2
    exit 0
  fi
  REPO=$(gh repo view --json nameWithOwner -q .nameWithOwner 2>/dev/null || true)
  if [[ -z "$REPO" ]]; then
    echo "当前目录不在 GitHub 仓库里（gh repo view 失败）。先 gh repo create 或 git remote add origin 再重跑。" >&2
    exit 1
  fi

  TAG="v$VERSION_NAME"
  echo "正在创建 GitHub Release $TAG …"
  gh release create "$TAG" "$APK_OUT" \
    --title "普院生活 $VERSION_NAME" \
    --notes-file "$NOTES_FILE" \
    || { echo "上传失败：确认已 gh auth login，且仓库已创建" >&2; exit 1; }

  ASSET_URL="https://github.com/$REPO/releases/download/$TAG/$APK_NAME"

  # 清单里的 apkUrl 必须是能直接下到字节的地址：
  # 网盘分享页、带跳转的短链都不行，客户端拿到的是 HTML 而不是 APK。
  # 这里把它换成刚上传的 release 资产直链，清单就能直接喂给静态源。
  if [[ -z "${PUYUAN_APK_URL:-}" ]]; then
    python - "$OUT_DIR/version.json" "$ASSET_URL" <<'PY'
import json, sys
path, url = sys.argv[1], sys.argv[2]
data = json.load(open(path, encoding="utf-8"))
data["apkUrl"] = url
json.dump(data, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
PY
    echo "已把 version.json 的 apkUrl 改成 release 直链"
  fi

  echo
  echo "Release 直链：$ASSET_URL"
  echo
  echo "接下来二选一："
  echo "  · 客户端走 GitHub 源：gradle.properties 填 puyuan.githubRepo=$REPO，然后重出包"
  echo "  · 客户端走静态源：把 $OUT_DIR/version.json 传到任意 HTTPS 静态位置（GitHub Pages / 对象存储 / 学校服务器），"
  echo "    再把 puyuan.updateUrl 指向它的地址"
fi
