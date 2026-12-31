import io.locallm.desktop.Engine;
import io.locallm.desktop.MultiServer;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 桌面端纯逻辑单元测试（不需要模型、不需要界面）。
 *
 * 直接跑在打包好的 fat jar 上：编译期用 jar 当 classpath，运行时也用它，
 * 所以测的就是要发出去的那份代码。
 *
 * 覆盖：版本比较、模型显示名、模型文件识别、whisper 结果清洗、
 * GPU 后端选择、别名去重/解析、端口分配。
 */
public class EngineLogicTest {

    private static final List<String> failed = new ArrayList<>();
    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("locallm-unit-");
        Path bin = Files.createDirectories(home.resolve("bin"));
        System.setProperty("locallm.home", home.toString());
        System.setProperty("locallm.bin", bin.toString());

        Engine engine = Engine.INSTANCE;
        MultiServer multi = MultiServer.INSTANCE;

        // 准备模型目录：两个对话模型 + 一个视觉投影 + 一个 whisper
        Path models = Files.createDirectories(home.resolve("models"));
        Files.write(models.resolve("Qwen2.5-0.5B-Instruct-Q4_K_M.gguf"), new byte[]{1});
        Files.write(models.resolve("SmolVLM2-2.2B-Instruct-Q8_0.gguf"), new byte[]{1});
        Files.write(models.resolve("mmproj-SmolVLM2-2.2B-Instruct-f16.gguf"), new byte[]{1});
        Files.write(models.resolve("ggml-tiny.bin"), new byte[]{1});

        section("数据目录");
        eq("models 目录落在 home 下", models.toString(), engine.getModelsDir().getAbsolutePath());
        eq("bin 目录可被 -Dlocallm.bin 覆盖", bin.toString(), engine.getBinDir().getAbsolutePath());

        section("版本比较");
        check("0.9.6 比 0.9.5 新", engine.newer("0.9.6", "0.9.5"));
        check("同版本不算更新", !engine.newer("0.9.6", "0.9.6"));
        check("0.10.0 比 0.9.9 新（不是字符串比较）", engine.newer("0.10.0", "0.9.9"));
        check("0.9.10 比 0.9.9 新", engine.newer("0.9.10", "0.9.9"));
        check("0.9 与 0.9.0 等价", !engine.newer("0.9", "0.9.0"));
        check("旧版本不触发更新", !engine.newer("0.8.4", "0.9.6"));
        check("带后缀的 tag 也能比", engine.newer("0.9.7-rc1", "0.9.6"));

        section("模型显示名");
        eq("量化后缀被去掉",
                "qwen2.5-0.5b-instruct", engine.shortName(new File("Qwen2.5-0.5B-Instruct-Q4_K_M.gguf")));
        eq("Q8_0 后缀同样去掉",
                "smolvlm2-2.2b-instruct", engine.shortName(new File("SmolVLM2-2.2B-Instruct-Q8_0.gguf")));
        check("名字全被过滤时有兜底",
                !engine.shortName(new File("Q4_K_M.gguf")).isEmpty());

        section("模型文件识别");
        check("普通 gguf 是对话模型", engine.isChatModel(new File("a.gguf")));
        check("mmproj 不算对话模型", !engine.isChatModel(new File("mmproj-a.gguf")));
        check("bin 不算对话模型", !engine.isChatModel(new File("ggml-tiny.bin")));
        eq("模型列表只有 2 个（排除 mmproj）", 2, engine.models().size());
        eq("whisper 模型单独列出", 1, engine.whisperModels().size());

        section("whisper 结果清洗");
        String raw = String.join("\n",
                "whisper_init_from_file_with_params_no_state: loading model",
                "ggml_init_cublas: found 0 CUDA devices",
                "[00:00:00.000 --> 00:00:02.000]  时间戳行",
                "main: processing 'a.wav'",
                "这是一段中文",
                "转写结果。",
                "decode_time = 88.10 ms");
        String clean = engine.cleanTranscript(raw);
        check("保留正文", clean.contains("这是一段中文") && clean.contains("转写结果。"), clean);
        check("日志行被过滤", !clean.contains("whisper_init") && !clean.contains("ggml_init"), clean);
        check("时间戳行被过滤", !clean.contains("["), clean);
        check("耗时行被过滤", !clean.contains("decode_time"), clean);
        check("多行合成一段", !clean.contains("\n"), clean);
        eq("空输入返回空串", "", engine.cleanTranscript(""));

        section("GPU 后端选择");
        Files.write(bin.resolve("llama-server"), new byte[]{1});
        eq("只有 CPU 二进制时后端是 cpu", "cpu", engine.gpuBackend());
        Files.write(bin.resolve("llama-server-vulkan"), new byte[]{1});
        eq("有 Vulkan 二进制时优先 Vulkan", "vulkan", engine.gpuBackend());
        eq("serverBin(gpu) 选 Vulkan", "llama-server-vulkan", engine.serverBin(true).getName());
        Files.write(bin.resolve("llama-server-cuda"), new byte[]{1});
        eq("CUDA 优先级高于 Vulkan", "cuda", engine.gpuBackend());
        eq("关掉 GPU 就用 CPU 二进制", "llama-server", engine.serverBin(false).getName());

        section("多实例别名与端口");
        eq("首个别名原样使用", "qwen", multi.uniqueAlias("qwen"));
        multi.getInstances().add(new MultiServer.Instance(1L, new File("a.gguf"), "qwen", 18000));
        eq("重名自动加 -2", "qwen-2", multi.uniqueAlias("qwen"));
        multi.getInstances().add(new MultiServer.Instance(2L, new File("b.gguf"), "qwen-2", 18001));
        eq("再加一个变 -3", "qwen-3", multi.uniqueAlias("qwen"));
        check("别名大小写不敏感", multi.resolve("QWEN") != null);
        eq("按别名精确解析", "qwen-2", multi.resolve("qwen-2").getAlias());
        eq("只给基础名时落到第一个实例", "qwen", multi.resolve("qwen").getAlias());
        check("不存在的别名返回 null", multi.resolve("nope") == null);
        eq("端口从占用位置往下顺延", 18002, autoBox(multi.freePort(18000, 18000)));
        eq("网关端口不会被分给实例", 18003, autoBox(multi.freePort(18002, 18002)));
        check("运行中实例计数正确", multi.running().size() == 2, "runnning=" + multi.running().size());

        System.out.println();
        System.out.println(String.format("桌面端单元测试：%d 通过，%d 失败", passed, failed.size()));
        for (String f : failed) System.out.println("  失败：" + f);
        System.exit(failed.isEmpty() ? 0 : 1);
    }

    private static int autoBox(Integer v) {
        return v == null ? -1 : v;
    }

    private static void section(String name) {
        System.out.println("== " + name);
    }

    private static void eq(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        check(name, ok, "期望 " + expected + "，实际 " + actual);
    }

    private static void check(String name, boolean ok) {
        check(name, ok, "");
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            passed++;
            System.out.println("  \u001b[1;32m✔\u001b[0m " + name);
        } else {
            failed.add(name + (detail.isEmpty() ? "" : " | " + detail));
            System.out.println("  \u001b[1;31m✘\u001b[0m " + name + (detail.isEmpty() ? "" : "\n      " + detail));
        }
    }
}
