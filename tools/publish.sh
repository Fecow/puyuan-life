#!/usr/bin/env bash
# 发版启动器：先切到工程目录，补齐更新源配置和代理，再交给 tools/release.sh。
#
# 用法（在 Git Bash 里，任意目录都可）：
#   bash publish.sh 1.0.1 --github      # 出 1.0.1 并上传 GitHub Release
#   bash publish.sh 1.0.1               # 只出包，不上传
#
# 之所以需要这个文件：Git Bash 里手打长路径容易出错，粘贴又会被括号粘贴的转义字符干扰，
# 所以把「切目录 + 补配置 + 读代理」这三步固定下来，只留一个短命令给手打。

set -euo pipefail

PROJECT=/d/WorkBuddy/2026-11-28-17-30-39/campus

if [[ ! -d "$PROJECT" ]]; then
  echo "工程目录不存在：$PROJECT" >&2
  exit 1
fi
cd "$PROJECT"
echo "工程目录：$(pwd)"

# ---------- 更新源：从 origin 推导，不硬编码仓库名 ----------
REPO=$(git remote get-url origin 2>/dev/null \
  | sed -E 's#.*github\.com[:/]##; s#\.git$##') || true
if [[ -n "${REPO:-}" ]] && ! grep -qE '^puyuan\.githubRepo=' gradle.properties; then
  echo "puyuan.githubRepo=$REPO" >> gradle.properties
  echo "已写入更新源：$REPO"
fi
echo "当前更新源：$(grep -E '^puyuan\.(githubRepo|updateUrl)=' gradle.properties | tr '\n' ' ')"

# ---------- 代理：gh 不读系统代理，只认环境变量 ----------
if [[ -z "${HTTPS_PROXY:-}" ]]; then
  PORT=$(reg query "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings" \
           //v ProxyServer 2>/dev/null | tr -d '\r' | grep -oE '[0-9.]+:[0-9]+' | head -1) || true
  if [[ -n "${PORT:-}" ]]; then
    export HTTPS_PROXY="http://$PORT"
    export HTTP_PROXY="http://$PORT"
    echo "已读取系统代理：$HTTPS_PROXY"
  fi
fi

# 上传前确认 gh 能用；用不了就别把两分钟的构建白跑一遍
if [[ "${*:-}" == *--github* ]]; then
  if ! command -v gh >/dev/null 2>&1; then
    echo "找不到 gh，无法上传。先装：winget install --id GitHub.cli" >&2
    exit 1
  fi
  if ! gh auth status >/dev/null 2>&1; then
    echo "gh 未登录，先跑 gh auth login" >&2
    exit 1
  fi
  echo "gh 已登录：$(gh api user -q .login 2>/dev/null || echo 未知)"
fi

echo
exec bash tools/release.sh "$@"
