package com.travelagent.travelplanner.common.logging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 汉字 → 拼音单字表，用于把中文查询串转成拼音，交给 ES 的拼音字段做纠错。
 *
 * <p>为什么需要它：中文错别字大多是同音字（西胡 → 西湖），而编辑距离在这两个字上
 * 与任何其它一字之差的名字等距，纯靠字面永远分不出「西湖」和「西厢」。
 * 把输入转成拼音再匹配 {@code namePinyin}，同音的候选才会浮上来。</p>
 *
 * <p>词表由 {@code scripts/kg-to-es.py} 旁边的一次性导出生成（从知识图谱的
 * 所有 POI 名称里抽字，共两千多字），因此它天然贴合本库实际用字；
 * 遇到词表外的字原样保留，不会让整串转换失败。多音字取默认读音，
 * 对「纠错建议」这个用途足够——它只需要把同音候选排到前面，不需要读音全对。</p>
 */
public final class PinyinDictionary {

    private static final Logger log = LoggerFactory.getLogger(PinyinDictionary.class);

    private static final String RESOURCE = "/pinyin-dict.json";

    private static final Map<Character, String> DICT = load();

    private PinyinDictionary() {
    }

    private static Map<Character, String> load() {
        Map<Character, String> map = new HashMap<>(4096);
        try (InputStream in = PinyinDictionary.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                log.warn("未找到拼音词表 {}，中文同音纠错将退化为字面纠错", RESOURCE);
                return map;
            }
            JsonNode root = new ObjectMapper().readTree(in);
            root.fields().forEachRemaining(entry -> {
                String key = entry.getKey();
                String value = entry.getValue().asText("");
                if (key.length() == 1 && !value.isBlank()) {
                    map.put(key.charAt(0), value);
                }
            });
            log.info("拼音词表加载完成，共 {} 个字", map.size());
        } catch (Exception ex) {
            log.warn("拼音词表加载失败，中文同音纠错退化为字面纠错: {}", ex.getMessage());
        }
        return map;
    }

    /**
     * 把中文串转成拼音串，非汉字原样保留（字母转小写）。
     *
     * <p>例：{@code 西湖 → xihu}、{@code 西胡3号 → xihu3hao}。
     * 词表里没有的字会被跳过，避免拼出半截拼音误导匹配。</p>
     *
     * @param text 待转换文本
     * @return 拼音串；没有可转换内容时返回空串
     */
    public static String toPinyin(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (char ch : text.toCharArray()) {
            String syllable = DICT.get(ch);
            if (syllable != null) {
                sb.append(syllable);
            } else if (ch >= 'a' && ch <= 'z') {
                sb.append(ch);
            } else if (ch >= 'A' && ch <= 'Z') {
                sb.append(Character.toLowerCase(ch));
            } else if (ch >= '0' && ch <= '9') {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * 严格版转换：只要有一个汉字不在词表里就返回 null。
     *
     * <p>纠错场景必须用这个版本。「嗯没事」里「嗯」不在词表，宽松版会拼出
     * 半截 {@code meishi}，进而匹配到「…美食园」这种完全无关的名字。</p>
     *
     * @param text 待转换文本
     * @return 完整拼音串；存在未收录汉字时返回 null
     */
    public static String toPinyinStrict(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (ch >= 0x4e00 && ch <= 0x9fff) {
                String syllable = DICT.get(ch);
                if (syllable == null) {
                    return null;
                }
                sb.append(syllable);
            } else if (ch >= 'a' && ch <= 'z') {
                sb.append(ch);
            } else if (ch >= 'A' && ch <= 'Z') {
                sb.append(Character.toLowerCase(ch));
            } else if (ch >= '0' && ch <= '9') {
                sb.append(ch);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 词表是否可用（为空时调用方应跳过拼音那一路召回）。
     *
     * @return true 表示至少加载到一个字
     */
    public static boolean available() {
        return !DICT.isEmpty();
    }
}
