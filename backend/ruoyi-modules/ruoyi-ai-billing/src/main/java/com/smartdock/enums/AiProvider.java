package com.smartdock.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import com.smartdock.domain.vo.AiProviderPresetVo;

import java.util.Arrays;
import java.util.List;

/**
 * OpenAI-compatible AI provider 预置。
 *
 * @author smartdock
 */
@Getter
@AllArgsConstructor
public enum AiProvider {

    /** OpenAI 官方 */
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini"),
    /** DeepSeek 深度求索 */
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
    /** 通义千问(阿里云) */
    QWEN("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    /** 智谱 GLM(智谱 AI/Z.AI) */
    ZHIPU("智谱/Z.AI", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"),
    /** Kimi(Moonshot) */
    KIMI("Kimi", "https://api.moonshot.ai/v1", "kimi-k2-0711-preview"),
    /** 百度千帆(文心一言) */
    BAIDU_QIANFAN("百度千帆", "https://qianfan.baidubce.com/v2", "ernie-4.0-8k-latest"),
    /** 腾讯混元 */
    TENCENT_HUNYUAN("腾讯混元", "https://api.hunyuan.cloud.tencent.com/v1", "hunyuan-pro"),
    /** 讯飞星火 */
    XFYUN_SPARK("讯飞星火", "https://spark-api-open.xf-yun.com/v1", "4.0Ultra"),
    /** MiniMax(国内站；2026-10-20 快刀批 Q9：api.minimax.cn/v1 为官方文档现行端点，api.minimaxi.com 为历史别名同样存活，国际站 api.minimax.io 走「自定义」自填；默认模型升 M3.1-Flash——能力规则与人民币价格种子见 baseline/02_reference.sql + migration) */
    MINIMAX("MiniMax", "https://api.minimax.cn/v1", "MiniMax-M3.1-Flash"),
    /** 硅基流动(聚合平台) */
    SILICONFLOW("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"),
    /** OpenCode Go 订阅网关(月订阅,含限免免费模型;调用侧须带自报UA+x-opencode-session头,见 AssistantModelFactory) */
    OPENCODE("OpenCode Go", "https://opencode.ai/zen/go/v1", "longcat-2.5-preview-free"),
    /** 阶跃星辰 StepFun(批C C3;Step-5-Preview 600B/27B激活,1M 上下文,文+图+视频输入) */
    STEPFUN("阶跃星辰", "https://api.stepfun.com/v1", "step-5-preview"),
    /** OpenRouter 聚合网关(业务批4 Q11:OpenAI 兼容端点 /chat/completions 直通;余额走专有端点 /key,见 ProbeClient) */
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-flash-latest"),
    /** Anthropic（Claude 官方；2026-12-16 照 ZCode 厂商目录补齐，模板走 Anthropic Messages） */
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", "claude-sonnet-5-5"),
    /** xAI（Grok；模板走 Responses） */
    XAI("xAI", "https://api.x.ai/v1", "grok-4.6"),
    /** 火山方舟（字节；兼容端点，模板走 Anthropic Messages） */
    VOLCENGINE("火山方舟", "https://ark.cn-beijing.volces.com/api/compatible", "doubao-seed-2.1-pro"),
    /** 小米 MiMo（Anthropic 兼容端点） */
    XIAOMI_MIMO("小米 MiMo", "https://api.xiaomimimo.com/anthropic", "mimo-v2.6-pro"),
    /** 腾讯 TokenHub（与腾讯混元不同产品；OpenAI 兼容端点，国内/新加坡两区模板） */
    TENCENT_TOKENHUB("腾讯 TokenHub", "https://tokenhub.tencentmaas.com/v1", "hy3"),
    /** Magpie 本地网关(2026-12-09 Q1-1:OpenAI 兼容聚合网关,服务端地址随部署变化,不预置域名——必须手填) */
    MAGPIE("Magpie（本地网关）", "", ""),
    /** 自定义(走用户自填 baseUrl/模型名) */
    CUSTOM("自定义", "", "");

    private final String label;
    private final String baseUrl;
    private final String modelName;

    public static List<AiProviderPresetVo> presets() {
        return Arrays.stream(values())
            .map(p -> new AiProviderPresetVo(p.name(), p.getLabel(), p.getBaseUrl(), p.getModelName(),
                AiApiFormat.CHAT_COMPLETIONS.name(), null))
            .toList();
    }

    public static boolean supported(String value) {
        return Arrays.stream(values()).anyMatch(p -> p.name().equals(value));
    }

    /**
     * 批1（2026-10-21 钥匙管理需求）：标准厂商地址自动接入——选了厂商就不该让人手填 URL。
     * 标准厂商返回官方默认地址（供空地址保存时自动补齐）；自定义/未知厂商返回 null（必须手填）。
     * 2026-12-09 Q1：MAGPIE 本地网关地址随部署变化、枚举里留空——同样返回 null 强制手填。
     */
    public static String defaultBaseUrl(String provider) {
        try {
            AiProvider p = valueOf(provider);
            return p.getBaseUrl() == null || p.getBaseUrl().isBlank() ? null : p.getBaseUrl();
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }
}
