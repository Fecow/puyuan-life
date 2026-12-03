#!/usr/bin/env bash
# 把工程推上 GitHub 的一次性初始化：设提交身份 → 提交 → 建公开仓库 → 推送。
#
# 用法（在 Git Bash 里）：
#   cd /d/WorkBuddy/2026-11-28-17-30-39/campus
#   bash tools/setup-github.sh            # 仓库名默认 puyuan-life
#   bash tools/setup-github.sh 我的仓库名   # 自定义仓库名
#
# 前置条件：gh 已安装且已完成 gh auth login。
# 这个脚本只做「已有本地提交 → 推到远端」，不会改版本号，也不会出包。

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
# 被复制到别处当启动器时，dirname 推出来的不是工程根，退回固定路径。
if [[ ! -f app/build.gradle.kts ]]; then
  cd /d/WorkBuddy/2026-11-28-17-30-39/campus
fi

REPO_NAME="${1:-puyuan-life}"

echo "工程目录：$(pwd)"
echo

# ---------- 1. 前置检查 ----------
if ! command -v gh >/dev/null 2>&1; then
  echo "找不到 gh（GitHub CLI）。装完并重开终端后再跑：" >&2
  echo "  winget install --id GitHub.cli" >&2
  exit 1
fi

if ! gh auth status >/dev/null 2>&1; then
  echo "gh 还没登录，先跑：" >&2
  echo "  gh auth login" >&2
  exit 1
fi

# ---------- 2. 提交身份 ----------
# 注意：变量不能叫 UID —— bash 里 UID 是只读内建变量，赋值会直接报错。
LOGIN=$(gh api user -q .login)
GHID=$(gh api user -q .id)
git config user.name "$LOGIN"
git config user.email "${GHID}+${LOGIN}@users.noreply.github.com"
echo "提交身份：$LOGIN <${GHID}+${LOGIN}@users.noreply.github.com>"

# ---------- 3. 提交 ----------
git add -A

# 签名文件进仓库等于把升级能力交出去，宁可停下也不提交。
# 这不是防谁，是防 .gitignore 哪天被改坏。
if git diff --cached --name-only | grep -qE '(^|/)(keystore\.properties|local\.properties)$|\.jks$|\.keystore$'; then
  echo "!! 暂存区里出现了签名或本机配置文件，已停止提交：" >&2
  git diff --cached --name-only | grep -E '(^|/)(keystore\.properties|local\.properties)$|\.jks$|\.keystore$' >&2
  echo "   检查 .gitignore 后重跑。" >&2
  exit 1
fi

if git rev-parse --verify HEAD >/dev/null 2>&1; then
  echo "已有提交，跳过 commit（工作区改动仍在，按需自己 add/commit）"
else
  git commit -m "普院生活 1.0.0：教务、洗澡、洗衣、学习通一站式校园 App"
fi

# ---------- 4. 建仓库并推送 ----------
if git remote get-url origin >/dev/null 2>&1; then
  echo "origin 已存在，直接推送"
  git push -u origin HEAD
else
  gh repo create "$REPO_NAME" --public --source=. --push
fi

REPO_FULL="$LOGIN/$REPO_NAME"
echo
echo "完成：https://github.com/$REPO_FULL"
echo
echo "下一步（两步，都在这个目录跑）："
echo "  echo \"puyuan.githubRepo=$REPO_FULL\" >> gradle.properties"
echo "  bash tools/release.sh 1.0.1 --github"
