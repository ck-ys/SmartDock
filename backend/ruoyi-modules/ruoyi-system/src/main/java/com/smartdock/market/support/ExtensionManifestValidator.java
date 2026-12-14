package com.smartdock.market.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.domain.SysExtension;
import org.dromara.common.core.exception.ServiceException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 扩展清单校验器（平台转向 B6，2026-12-14）。
 *
 * <p>官方清单（classpath JSON）与超管自定义源（粘贴的清单 JSON）共用同一套校验：
 * kind 只许三值、ext_key 正则、每类载荷过得了对应处理器的校验——技能标识正则 / 说明
 * 非空 ≤1024 / 正文非空 ≤20000；连接器服务名正则、URL 只收 http/https 形态，且地址
 * 不许带账号口令、不许带查询参数、清单里不许写请求头（宿主机白名单与请求头都由
 * 装好后的 {@code McpServerConfigService} 把关，这里不碰）；主题色板只收 warm/cool。
 * 校验不过抛 {@code ServiceException} 人话报错。</p>
 *
 * <p>纯函数（每次 new ObjectMapper，不碰 Spring 的 JsonUtils——那玩意在纯单测里静态
 * 初始化会炸，见 backend/AGENTS.md）。</p>
 *
 * @author smartdock
 */
public final class ExtensionManifestValidator {

    /** 自定义源清单大小上限（工单 B6 §4：≤200KB） */
    public static final int MAX_MANIFEST_BYTES = 200 * 1024;

    /** 扩展标识：与 assistant_skill 的技能标识同款正则（小写英数中划线，≤64 位） */
    public static final Pattern EXT_KEY_PATTERN = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    /** 连接器服务名：沿用 McpServerConfigService 的正则（3-30 位小写英数下划线，字母开头） */
    public static final Pattern SERVER_NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]{2,29}");

    /** 最低角色取值（沿用管理台保存校验的口径） */
    private static final Set<String> MIN_ROLES = Set.of("member", "publisher", "admin");

    private static final Set<String> KINDS = Set.of(
        SysExtension.KIND_SKILL_PACK, SysExtension.KIND_CONNECTOR, SysExtension.KIND_THEME);

    private static final int NAME_MAX = 64;
    private static final int SUMMARY_MAX = 200;
    private static final int VERSION_MAX = 32;
    private static final int TAGS_MAX = 200;
    private static final int SKILL_DESC_MAX = 1024;
    private static final int SKILL_BODY_MAX = 20_000;

    private ExtensionManifestValidator() {
    }

    /**
     * 解析并整单校验一份清单 JSON。结构：{@code {"extensions":[{...}]}}，与官方清单的
     * extensions 元素同构（source 段由调用方单独给，不在这里）。
     *
     * @return 校验通过的条目列表（未填 id / sourceId / enabled，由调用方补）
     */
    public static List<SysExtension> parseManifest(String manifest) {
        byte[] bytes = manifest == null ? new byte[0] : manifest.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_MANIFEST_BYTES) {
            throw new ServiceException("清单太大（" + bytes.length + " 字节 > 上限 " + MAX_MANIFEST_BYTES
                + " 字节）——一份来源清单装 6-10 个条目足够了");
        }
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(manifest == null ? "" : manifest);
        } catch (Exception e) {
            throw new ServiceException("清单不是合法 JSON：" + rootMessage(e));
        }
        JsonNode items = root.get("extensions");
        if (items == null || !items.isArray() || items.isEmpty()) {
            throw new ServiceException("清单要有 extensions 数组且至少一项（结构见官方清单 official-catalog.json）");
        }
        if (items.size() > 100) {
            throw new ServiceException("清单条目太多（" + items.size() + " > 100）——市场 v1 只做官方策展式小清单");
        }
        List<SysExtension> out = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (JsonNode item : items) {
            SysExtension ext = parseItem(item);
            if (!seenKeys.add(ext.getExtKey())) {
                throw new ServiceException("清单里有重复的扩展标识：" + ext.getExtKey());
            }
            out.add(ext);
        }
        return out;
    }

    /** 校验单条条目（官方清单灌种与单测复用）：字段长度 / kind / ext_key / 载荷逐项过 */
    public static SysExtension parseItem(JsonNode item) {
        if (item == null || !item.isObject()) {
            throw new ServiceException("清单条目必须是对象");
        }
        SysExtension ext = new SysExtension();
        String extKey = text(item, "extKey");
        if (extKey == null || !EXT_KEY_PATTERN.matcher(extKey).matches()) {
            throw new ServiceException("extKey 只能是英文小写/数字/中划线（≤64 位），收到：" + extKey);
        }
        ext.setExtKey(extKey);
        String kind = text(item, "kind");
        if (!KINDS.contains(kind)) {
            throw new ServiceException("「" + extKey + "」的 kind 只支持 SKILL_PACK / CONNECTOR / THEME，收到：" + kind);
        }
        ext.setKind(kind);
        String name = text(item, "name");
        if (name == null || name.isBlank()) {
            throw new ServiceException("「" + extKey + "」缺 name");
        }
        if (name.length() > NAME_MAX) {
            throw new ServiceException("「" + extKey + "」的 name 超长（> " + NAME_MAX + " 字）");
        }
        ext.setName(name);
        String summary = text(item, "summary");
        if (summary != null && summary.length() > SUMMARY_MAX) {
            throw new ServiceException("「" + extKey + "」的 summary 超长（> " + SUMMARY_MAX + " 字）");
        }
        ext.setSummary(summary);
        ext.setDescription(text(item, "description"));
        String version = text(item, "version");
        if (version == null || version.isBlank()) {
            throw new ServiceException("「" + extKey + "」缺 version（三段数字版本，如 1.0.0）");
        }
        if (version.length() > VERSION_MAX) {
            throw new ServiceException("「" + extKey + "」的 version 超长（> " + VERSION_MAX + " 字）");
        }
        ext.setVersion(version);
        String minApp = text(item, "minAppVersion");
        if (minApp != null && minApp.length() > VERSION_MAX) {
            throw new ServiceException("「" + extKey + "」的 minAppVersion 超长");
        }
        ext.setMinAppVersion(minApp);
        JsonNode tags = item.get("tags");
        if (tags != null) {
            if (!tags.isArray()) {
                throw new ServiceException("「" + extKey + "」的 tags 要是字符串数组");
            }
            StringBuilder joined = new StringBuilder();
            for (JsonNode tag : tags) {
                if (joined.length() > 0) {
                    joined.append(',');
                }
                joined.append(tag.asText());
            }
            if (joined.length() > TAGS_MAX) {
                throw new ServiceException("「" + extKey + "」的 tags 拼起来超长（> " + TAGS_MAX + " 字）");
            }
            ext.setTags(joined.toString());
        }
        ext.setChangelog(text(item, "changelog"));
        JsonNode payload = item.get("payload");
        if (payload == null || !payload.isObject()) {
            throw new ServiceException("「" + extKey + "」缺 payload 对象（各类别的字段见工单 §3/§5）");
        }
        switch (kind) {
            case SysExtension.KIND_SKILL_PACK -> validateSkillPack(extKey, payload);
            case SysExtension.KIND_CONNECTOR -> validateConnector(extKey, payload);
            default -> validateTheme(extKey, payload);
        }
        ext.setPayload(payload.toString());
        return ext;
    }

    /** sha-256 十六进制小写（清单指纹；varchar(64) 正好装下） */
    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM 没有 SHA-256", impossible);
        }
    }

    /** 技能包载荷：逐个技能过管理台同款校验（标识正则 / 说明非空 ≤1024 / 正文非空 ≤20000 / 最低角色取值） */
    private static void validateSkillPack(String extKey, JsonNode payload) {
        JsonNode skills = payload.get("skills");
        if (skills == null || !skills.isArray() || skills.isEmpty()) {
            throw new ServiceException("「" + extKey + "」是技能包，payload.skills 要是非空数组");
        }
        if (skills.size() > 10) {
            throw new ServiceException("「" + extKey + "」一包最多 10 个技能（收到 " + skills.size() + " 个）");
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode skill : skills) {
            String skillId = text(skill, "skillId");
            if (skillId == null || !EXT_KEY_PATTERN.matcher(skillId).matches()) {
                throw new ServiceException("「" + extKey + "」包里的 skillId 只能是英文小写/数字/中划线（≤64 位），收到：" + skillId);
            }
            if (!seen.add(skillId)) {
                throw new ServiceException("「" + extKey + "」包里有重复 skillId：" + skillId);
            }
            String displayName = text(skill, "displayName");
            if (displayName != null && displayName.length() > NAME_MAX) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 的 displayName 超长（> " + NAME_MAX + " 字）");
            }
            String description = text(skill, "description");
            if (description == null || description.isBlank()) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 缺一句话说明——它是助手判断什么时候用这个技能的唯一依据");
            }
            if (description.length() > SKILL_DESC_MAX) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 的一句话说明超长（"
                    + description.length() + " > " + SKILL_DESC_MAX + "）");
            }
            String body = text(skill, "body");
            if (body == null || body.isBlank()) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 缺正文");
            }
            if (body.length() > SKILL_BODY_MAX) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 的正文超长（"
                    + body.length() + " > " + SKILL_BODY_MAX + " 字上限）");
            }
            String minRole = text(skill, "minRole");
            if (minRole != null && !minRole.isBlank() && !MIN_ROLES.contains(minRole)) {
                throw new ServiceException("「" + extKey + "」里 " + skillId + " 的 minRole 只能是 member/publisher/admin，收到：" + minRole);
            }
        }
    }

    /** 连接器载荷：服务名正则 + 传输类型只收 HTTP/SSE + URL 形态（宿主白名单留给安装时校验） */
    private static void validateConnector(String extKey, JsonNode payload) {
        String serverName = text(payload, "serverName");
        if (serverName == null || !SERVER_NAME_PATTERN.matcher(serverName).matches()) {
            throw new ServiceException("「" + extKey + "」的服务名限 3-30 位小写字母/数字/下划线且字母开头，收到：" + serverName);
        }
        String transport = text(payload, "transportType");
        if (!"STREAMABLE_HTTP".equals(transport) && !"SSE".equals(transport)) {
            throw new ServiceException("「" + extKey + "」的 transportType 只支持 STREAMABLE_HTTP / SSE（市场不装 STDIO 模板），收到：" + transport);
        }
        String url = text(payload, "url");
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new ServiceException("「" + extKey + "」的服务地址要以 http:// 或 https:// 开头，收到：" + url);
        }
        java.net.URI uri;
        try {
            uri = java.net.URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new ServiceException("「" + extKey + "」的服务地址格式不正确：" + url);
        }
        // R1-1：地址里带账号口令 / 查询参数一律拒；报错不回显地址本身（回显等于又泄一次）
        if (uri.getRawUserInfo() != null) {
            throw new ServiceException("「" + extKey + "」的服务地址里不能带账号或令牌（形如 用户:口令@主机）；"
                + "钥匙等装好后到「能力中心 → MCP」填");
        }
        if (uri.getRawQuery() != null) {
            throw new ServiceException("「" + extKey + "」的服务地址不能带查询参数；"
                + "需要参数的地址等装好后到「能力中心 → MCP」改");
        }
        // R1-1：清单里不许写请求头（钥匙会明文留在清单和操作日志里），装好后到 MCP 页填
        JsonNode headers = payload.get("headers");
        if (headers != null && !headers.isNull()) {
            throw new ServiceException("「" + extKey + "」的清单里不能写请求头（钥匙会明文留在清单和操作日志里）；"
                + "装好后到「能力中心 → MCP」填");
        }
    }

    /** 主题载荷：palette 只收 warm / cool（归一化用 ThemePalettes 的口径） */
    private static void validateTheme(String extKey, JsonNode payload) {
        String palette = text(payload, "palette");
        if (palette == null || ( !"warm".equals(palette) && !"cool".equals(palette))) {
            throw new ServiceException("「" + extKey + "」的 palette 只支持 warm / cool，收到：" + palette);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String rootMessage(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 200 ? msg.substring(0, 200) + "…" : msg;
    }
}
