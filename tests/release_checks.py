#!/usr/bin/env python3
"""发布与更新源检查：各端“自动更新 / 国内镜像回退”依赖的外部事实。

这类检查不碰你自己机器上的代码，而是验证对外承诺还成立：
- GitHub 最新版有各端安装包（桌面按 .msi/.zip/.dmg 挑，Android 按 .apk 挑）
- Gitee 镜像的 latest 与 GitHub 是同一个版本（否则回退会拿到旧版）
- Android / iOS 在镜像侧拼出来的 APK 直链确实能下载
- README 里的一键安装地址可用

需要联网；离线环境可以 `--offline` 跳过。
用法：python3 tests/release_checks.py [--offline]
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GH_REPO = "wanan7379/LocalLM"
GITEE_REPO = "wananonline/LocalLM"
passed, failed = [], []


def check(name, ok, detail=""):
    if ok:
        passed.append(name)
        print(f"  \033[1;32m✔\033[0m {name}")
    else:
        failed.append((name, detail))
        print(f"  \033[1;31m✘\033[0m {name}" + (f"\n      {detail}" if detail else ""))


def curl(url, head_only=False):
    cmd = ["curl", "-sS", "-L", "--retry", "3", "--retry-delay", "2", "--retry-all-errors",
           "-m", "60", "-o", "/dev/null", "-w", "%{http_code}"]
    if head_only:
        cmd += ["-r", "0-64"]
    cmd.append(url)
    r = subprocess.run(cmd, capture_output=True, text=True)
    return r.stdout.strip()


def curl_json(url, tries=3):
    """Gitee 偶尔 TLS 抖动，解析失败就重试几次"""
    for _ in range(tries):
        r = subprocess.run(["curl", "-sS", "-L", "--retry", "3", "--retry-delay", "2",
                            "--retry-all-errors", "-m", "60", url], capture_output=True, text=True)
        try:
            return json.loads(r.stdout)
        except json.JSONDecodeError:
            continue
    return {}


def main():
    if "--offline" in sys.argv:
        print("离线模式：跳过发布检查")
        return 0

    code_version = re.search(r'const val VERSION = "([^"]+)"',
                             (ROOT / "desktop/src/main/kotlin/io/locallm/desktop/Engine.kt").read_text()).group(1)

    print("== GitHub Releases")
    gh = curl_json(f"https://api.github.com/repos/{GH_REPO}/releases/latest")
    gh_tag = gh.get("tag_name", "")
    gh_assets = {a.get("name") for a in gh.get("assets") or []}
    check("能读到 GitHub 最新版", bool(gh_tag), str(gh)[:200])
    for asset in ("win64.zip", "win64.msi", "macos-arm64.dmg", "linux-x64.deb", "SHA256SUMS"):
        check(f"GitHub 最新版含 {asset}", any(a.endswith(asset) for a in gh_assets),
              ", ".join(sorted(gh_assets))[:300])
    apk = [a for a in gh_assets if a.endswith("arm64-debug.apk")]
    check("GitHub 最新版含 Android APK", bool(apk), ", ".join(sorted(gh_assets))[:300])
    check("代码版本与 GitHub 最新 tag 一致", gh_tag in ("", f"v{code_version}"),
          f"代码 {code_version} vs tag {gh_tag}（未发布时忽略）")

    print("== Gitee 镜像（各端 GitHub 失败后的回退）")
    gitee = curl_json(f"https://gitee.com/api/v5/repos/{GITEE_REPO}/releases/latest")
    gitee_tag = gitee.get("tag_name", "")
    check("Gitee latest 匿名可读（客户端不带 token）", bool(gitee_tag), str(gitee)[:200])
    check("Gitee latest 与 GitHub 是同一版本", gitee_tag == gh_tag, f"{gitee_tag} vs {gh_tag}")
    gitee_assets = {a.get("name") for a in gitee.get("assets") or []}
    check("Gitee latest 有 APK 资产", any(a.endswith(".apk") for a in gitee_assets),
          ", ".join(sorted(gitee_assets))[:300])

    ver = gitee_tag.lstrip("vV")
    guess = f"https://gitee.com/{GITEE_REPO}/releases/download/{gitee_tag}/LocalLM-{ver}-arm64-debug.apk"
    check("Android 拼的 Gitee APK 直链可用", curl(guess, head_only=True) in ("200", "206"), guess)
    page = f"https://gitee.com/{GITEE_REPO}/releases"
    codes = [curl(page) for _ in range(3)]
    check("Gitee 发行版页面可访问", any(c in ("200", "301", "302") for c in codes), f"{page} -> {codes}")

    print("== 安装脚本地址")
    for name, url in (
        ("install.sh", f"https://raw.githubusercontent.com/{GH_REPO}/main/scripts/install.sh"),
        ("install.ps1", f"https://raw.githubusercontent.com/{GH_REPO}/main/scripts/install.ps1"),
        ("install-cuda.sh", f"https://raw.githubusercontent.com/{GH_REPO}/main/scripts/install-cuda.sh"),
    ):
        check(f"README 里的 {name} 能下载", curl(url, head_only=True) in ("200", "206"), url)

    print()
    print(f"发布检查：{len(passed)} 通过，{len(failed)} 失败")
    for name, detail in failed:
        print(f"  失败：{name} | {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
