import io.locallm.desktop.Corpus;
import io.locallm.desktop.Engine;
import io.locallm.desktop.MultiServer;
import io.locallm.desktop.TrainLog;
import io.locallm.desktop.TrainOptions;
import io.locallm.desktop.TrainParams;
import io.locallm.desktop.TrainProgress;
import io.locallm.desktop.Trainer;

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
        check("0.9.7 比 0.9.5 新", engine.newer("0.9.7", "0.9.5"));
        check("同版本不算更新", !engine.newer("0.9.7", "0.9.7"));
        check("0.10.0 比 0.9.9 新（不是字符串比较）", engine.newer("0.10.0", "0.9.9"));
        check("0.9.10 比 0.9.9 新", engine.newer("0.9.10", "0.9.9"));
        check("0.9 与 0.9.0 等价", !engine.newer("0.9", "0.9.0"));
        check("旧版本不触发更新", !engine.newer("0.8.4", "0.9.7"));
        check("带后缀的 tag 也能比", engine.newer("0.9.8-rc1", "0.9.7"));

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

        section("训练：语料切段");
        String longText = "第一段内容".repeat(50) + "\n" + "第二段内容".repeat(50);
        java.util.List<String> parts = Corpus.INSTANCE.chunks(longText, 200);
        check("按字符切段", parts.size() >= 2, "parts=" + parts.size());
        check("每段不超过上限太多",
                parts.stream().allMatch(p -> p.length() <= 400),
                "max=" + parts.stream().mapToInt(String::length).max().orElse(0));
        eq("空文本没有段", 0, Corpus.INSTANCE.chunks("", 200).size());

        section("训练：markdown 清洗");
        String md = "# 标题\n\n正文**加粗**内容\n\n```\ncode block\n```\n[链接](https://a.b)\n";
        String stripped = Corpus.INSTANCE.stripMarkup(md);
        check("去掉代码块", !stripped.contains("code block"), stripped);
        check("保留链接文字、去掉地址", stripped.contains("链接") && !stripped.contains("https://a.b"), stripped);
        check("去掉井号", !stripped.contains("#"), stripped);

        section("训练：数据集生成");
        java.util.List<Corpus.Source> sources = new ArrayList<>();
        sources.add(new Corpus.Source("测试文档", "这是一段足够长的正文内容，用来生成训练语料。".repeat(12)));
        sources.add(new Corpus.Source("测试文档", "这是一段足够长的正文内容，用来生成训练语料。".repeat(12)));
        kotlin.Pair<String, Integer> ds = Corpus.INSTANCE.dataset(sources, 600, 20);
        check("生成问答格式",
                ds.getFirst().startsWith("问：《测试文档》") && ds.getFirst().contains("\n答："),
                ds.getFirst().substring(0, Math.min(80, ds.getFirst().length())));
        eq("重复来源去重成一段", 1, ds.getSecond().intValue());

        section("训练：语料落盘");
        Path dsDir = Files.createDirectories(home.resolve("datasets"));
        Corpus.Result corpus = Corpus.INSTANCE.build(sources, 600, 20, dsDir.toFile());
        check("写出数据集文件", corpus.getFile().exists() && corpus.getChars() > 200, corpus.getFile().getName());
        check("文件名带 dataset- 前缀", corpus.getFile().getName().startsWith("dataset-"), corpus.getFile().getName());
        eq("段数与生成时一致", ds.getSecond().intValue(), corpus.getChunks());

        section("训练：进度解析");
        TrainProgress p0 = new TrainProgress(0, 0f, null, 0f);
        TrainProgress p1 = TrainLog.INSTANCE.parse("llama_finetune: data=5/100 loss=2.345", p0, 2);
        check("解析 data 与 loss",
                p1 != null && p1.getLoss() != null && Math.abs(p1.getLoss() - 2.345) < 1e-9,
                String.valueOf(p1));
        check("两轮训练时进度约 2.5%", Math.abs(p1.getPercent() - 2.5f) < 0.2f, p1.getPercent() + "%");
        TrainProgress p2 = TrainLog.INSTANCE.parse("data=2/100 loss=1.0", p1, 2);
        eq("进度回卷进入第二轮", 1, p2.getEpoch());
        check("总进度过半", p2.getPercent() > 50f, p2.getPercent() + "%");
        check("无关行不产生进度", TrainLog.INSTANCE.parse("llama_model_loader: loaded model", p2, 2) == null);
        TrainProgress p3 = TrainLog.INSTANCE.parse("loss=0.987", p2, 2);
        check("只有 loss 也能更新", p3 != null && Math.abs(p3.getLoss() - 0.987) < 1e-9, String.valueOf(p3));

        section("训练：参数与命令行");
        TrainParams.INSTANCE.setEpochs(2);
        TrainParams.INSTANCE.setCtxSize(256);
        TrainParams.INSTANCE.setLearningRate("1e-4");
        TrainParams.INSTANCE.setOptimizer("adamw");
        TrainParams.INSTANCE.setSeed(7);
        TrainParams.INSTANCE.setThreads(3);
        java.util.List<String> cmd = Trainer.INSTANCE.args(new File("/x/llama-finetune"),
                new File("/m/base.gguf"), new File("/d/dataset.txt"), new File("/m/out.gguf"),
                TrainParams.INSTANCE.options());
        check("命令带 -m/-f/-o", cmd.contains("-m") && cmd.contains("-f") && cmd.contains("-o"), cmd.toString());
        check("epochs 透传", cmd.get(cmd.indexOf("--epochs") + 1).equals("2"), cmd.toString());
        check("ctx 同时给 -c/-b/-ub", cmd.contains("-c") && cmd.contains("-b") && cmd.contains("-ub"), cmd.toString());
        check("优化器与学习率透传",
                cmd.get(cmd.indexOf("-opt") + 1).equals("adamw")
                        && cmd.get(cmd.indexOf("-lr") + 1).equals("1e-4"), cmd.toString());
        check("线程数用设置值", cmd.get(cmd.indexOf("-t") + 1).equals("3"), cmd.toString());
        check("seed 透传", cmd.get(cmd.indexOf("--seed") + 1).equals("7"), cmd.toString());
        check("不做验证集切分", cmd.contains("-val-split"), cmd.toString());
        check("F32 基座可直训", Trainer.INSTANCE.isF32(new File("llama-3-1B-f32.gguf")));
        check("量化基座需先转 F32", !Trainer.INSTANCE.isF32(new File("llama-3-1B-Q4_K_M.gguf")));
        check("参数摘要含轮数与优化器",
                TrainParams.INSTANCE.summary().contains("2 轮")
                        && TrainParams.INSTANCE.summary().contains("adamw"),
                TrainParams.INSTANCE.summary());

        section("训练：参数快照与越界收回");
        TrainOptions messy = new TrainOptions(-1, 0, "abc", "SGD", 99999999, -5, 10, 5000);
        TrainOptions fixed = messy.clamped();
        eq("轮数收回到 1", 1, fixed.getEpochs());
        eq("ctx 收回到 128", 128, fixed.getCtxSize());
        eq("非法学习率回落 1e-4", "1e-4", fixed.getLearningRate());
        eq("优化器统一小写", "sgd", fixed.getOptimizer());
        eq("seed 收到上限", 1000000, fixed.getSeed());
        eq("线程数不为负", 0, fixed.getThreads());
        eq("分块字符收回到 200", 200, fixed.getChunkChars());
        eq("每源段数收到上限", 200, fixed.getChunksPerPage());

        section("训练：跑通一次假训练器");
        File fake = new File(bin.toFile(), "llama-finetune");
        String script = "#!/bin/sh\n"
                + "out=\"\"\n"
                + "while [ $# -gt 0 ]; do\n"
                + "  case \"$1\" in -o) out=\"$2\"; shift 2;; *) shift;; esac\n"
                + "done\n"
                + "echo 'llama_model_loader: loaded model'\n"
                + "echo 'data=1/2 loss=3.210'\n"
                + "echo 'data=2/2 loss=1.500'\n"
                + "printf 'GGUFfake' > \"$out\"\n"
                + "exit 0\n";
        Files.write(fake.toPath(), script.getBytes(StandardCharsets.UTF_8));
        check("假训练器设为可执行", fake.setExecutable(true));
        TrainParams.INSTANCE.setTrainerPath(fake.getAbsolutePath());
        TrainParams.INSTANCE.setEpochs(1);
        java.util.List<String> trainLogs = new ArrayList<>();
        java.util.List<TrainProgress> seen = new ArrayList<>();
        File outFile = new File(home.toFile(), "models/trained-test.gguf");
        int code = Trainer.INSTANCE.run(new File("/m/base.gguf"), new File("/d/dataset.txt"), outFile,
                TrainParams.INSTANCE.options(),
                line -> {
                    trainLogs.add(line);
                    return kotlin.Unit.INSTANCE;
                },
                pr -> {
                    seen.add(pr);
                    return kotlin.Unit.INSTANCE;
                });
        eq("自定义训练器被调用且退出码 0", 0, code);
        check("训练日志逐行回调", trainLogs.size() >= 3, "logs=" + trainLogs.size());
        check("进度被逐条解析", seen.size() >= 2, "seen=" + seen.size());
        check("进度收敛到 100%",
                !seen.isEmpty() && seen.get(seen.size() - 1).getPercent() >= 99f,
                seen.isEmpty() ? "none" : seen.get(seen.size() - 1).getPercent() + "%");
        check("训练产物落盘", outFile.exists() && outFile.length() > 0, String.valueOf(outFile.length()));
        check("生成了训练日志文件",
                Trainer.INSTANCE.getLastLog() != null && new File(Trainer.INSTANCE.getLastLog()).exists(),
                Trainer.INSTANCE.getLastLog());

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
