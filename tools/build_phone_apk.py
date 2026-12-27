#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CW2Phone 构建封装（Gradle）。

历史：v0.1.0 用 aapt2/javac/d8 手工打包；v0.2.0 起接入开源液态玻璃库
（com.github.QWEA0:liquidglass），AAR 依赖 + Kotlin 运行时由 Gradle 管理。

用法（在仓库根目录）：
    python tools/build_phone_apk.py --task assembleRelease `
        --gradle "C:/.../gradle-8.13/bin/gradle.bat" `
        --gradle-home "C:/.../.gradle" --sdk "C:/Android/Sdk" --java-home "C:/Program Files/Java/jdk-17"

说明：
  * Windows 上 aapt2 不能处理中文路径，所以先把本仓库的源码复制到纯 ASCII 的 --stage
    目录再交给 Gradle；产物复制回 CW2Phone.apk（release）或 CW2Phone-debug.apk。
  * 依赖来自 google() / mavenCentral() / jitpack.io，首次构建需要联网。
  * 库的原生 .so 只有 arm64-v8a / armeabi-v7a；x86_64 模拟器预览时可加 --emu（仅 debug），
    打包时去掉 lib 目录，AGSL 管线不需要原生库。
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

PHONE = Path(__file__).resolve().parent.parent


def main():
    ap = argparse.ArgumentParser(description="Build CW2Phone APK with Gradle (ASCII staging)")
    ap.add_argument("--task", default="assembleRelease", choices=["assembleRelease", "assembleDebug"])
    ap.add_argument("--out", default=None, help="输出 APK 路径（默认 CW2Phone.apk 或 CW2Phone-debug.apk）")
    ap.add_argument("--stage", default=None, help="ASCII 构建暂存目录（默认 %%LOCALAPPDATA%%/cw2phone_apk_build）")
    ap.add_argument("--gradle", default=os.environ.get("GRADLE_BAT", "gradle.bat"), help="gradle.bat / gradle 可执行文件")
    ap.add_argument("--gradle-home", default=os.environ.get("GRADLE_USER_HOME"), help="GRADLE_USER_HOME（依赖缓存）")
    ap.add_argument("--sdk", default=os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT"))
    ap.add_argument("--java-home", default=os.environ.get("JAVA_HOME"))
    ap.add_argument("--emu", action="store_true", help="仅 debug：去掉 arm 原生库，便于 x86_64 模拟器安装")
    args = ap.parse_args()

    if args.stage is None:
        base = os.environ.get("LOCALAPPDATA") or str(Path.home())
        args.stage = str(Path(base) / "cw2phone_apk_build")
    stage = Path(args.stage).resolve()
    if not str(stage).isascii():
        sys.exit("--stage 必须是纯 ASCII 路径（Windows 的 aapt2 不接受中文路径）")
    if stage == PHONE or PHONE in stage.parents:
        sys.exit("--stage 不能位于本仓库目录内（会递归复制）")

    stage.mkdir(parents=True, exist_ok=True)
    for name in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "AndroidManifest.xml"):
        shutil.copy2(PHONE / name, stage / name)
    for name in ("src", "res"):
        dst = stage / name
        if dst.exists():
            shutil.rmtree(dst)
        shutil.copytree(PHONE / name, dst, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
    ks = PHONE / "tools" / "debug.keystore"
    (stage / "tools").mkdir(exist_ok=True)
    shutil.copy2(ks, stage / "tools" / "debug.keystore")

    env = os.environ.copy()
    if args.java_home:
        env["JAVA_HOME"] = args.java_home
        env["PATH"] = str(Path(args.java_home) / "bin") + os.pathsep + env.get("PATH", "")
    if args.sdk:
        env["ANDROID_HOME"] = args.sdk
        env["ANDROID_SDK_ROOT"] = args.sdk
    if args.gradle_home:
        env["GRADLE_USER_HOME"] = args.gradle_home
    tmp = stage / "tmp"
    tmp.mkdir(exist_ok=True)
    env["TMP"] = str(tmp)
    env["TEMP"] = str(tmp)

    gradle = args.gradle
    if os.name == "nt" and gradle.lower().endswith((".bat", ".cmd")):
        cmd = [os.environ.get("COMSPEC", "cmd.exe"), "/c", gradle]
    else:
        cmd = [gradle]
    cmd += ["-p", str(stage), args.task, "--console=plain"]
    if args.emu:
        if not args.task.endswith("Debug"):
            sys.exit("--emu 只用于 assembleDebug")
        cmd.append("-Pemu")
    print(">", " ".join(cmd))
    rc = subprocess.run(cmd, env=env).returncode
    if rc != 0:
        sys.exit(rc)

    variant = "release" if args.task.endswith("Release") else "debug"
    apk = stage / "build" / "outputs" / "apk" / variant / ("CW2Phone-" + variant + ".apk")
    if not apk.is_file():
        sys.exit("构建成功但未找到 APK: " + str(apk))
    out = Path(args.out) if args.out else PHONE / ("CW2Phone.apk" if variant == "release" else "CW2Phone-debug.apk")
    out.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(apk, out)
    print("APK:", out, "(%d bytes)" % out.stat().st_size)
    return 0


if __name__ == "__main__":
    sys.exit(main())
