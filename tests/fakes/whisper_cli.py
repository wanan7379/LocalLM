#!/usr/bin/env python3
"""测试替身：假装是 whisper.cpp 的 whisper-cli。

真实 whisper-cli 的行为：结果写 stdout，日志（init/时间戳/miniaudio）写 stderr。
这里故意混入日志行，用来验证网关/桌面端的 cleanTranscript 过滤是否生效，
并把调用参数写进 $WHISPER_LOG，便于断言 -l / -f 等参数正确。
"""
import json
import os
import sys

ARGS = sys.argv[1:]


def arg(name, default=""):
    return ARGS[ARGS.index(name) + 1] if name in ARGS else default


log = os.environ.get("WHISPER_LOG")
if log:
    with open(log, "a", encoding="utf-8") as f:
        f.write(json.dumps(ARGS, ensure_ascii=False) + "\n")

sys.stderr.write(
    "whisper_init_from_file_with_params_no_state: loading model\n"
    "ggml_init_cublas: found 0 CUDA devices\n"
    "miniaudio: backend pulseaudio, device default\n"
    "system_info: n_threads = 4\n"
)
sys.stdout.write(
    "whisper_print_timings: load time = 12.34 ms\n"
    "[00:00:00.000 --> 00:00:02.000]  这是一段测试语音\n"
    "你好，这是本地模型转写结果。\n"
    "decode_time = 88.10 ms\n"
)
sys.stdout.flush()
sys.exit(0)
