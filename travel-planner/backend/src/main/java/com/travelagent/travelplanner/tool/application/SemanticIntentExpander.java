package com.travelagent.travelplanner.tool.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 口语意图 → 景区名特征词的扩展词典。
 *
 * <p>当前检索引擎只有全国 5A 景区库的名称/全名全文索引（MySQL 直连），没有向量模型，
 * 因此「爬山」「带小孩玩」这类描述性查询天然零命中。这里用一份领域词典把意图词
 * 翻成景区名里常见的特征字（山/峰/岭…），供语义检索做召回扩展，
 * 让没有向量能力的环境也能给出「语义化」的结果。</p>
 *
 * <p>词典按「一个意图词 → 若干特征词」组织；扩展时把所有命中意图词的特征词去重合并，
 * 顺序稳定（先命中的意图词先出），并限制条数避免 LIKE 条件膨胀。</p>
 */
public final class SemanticIntentExpander {

    /** 单次扩展最多返回的特征词个数。 */
    public static final int MAX_TERMS = 10;

    /** 每个命中意图词最多贡献的特征词个数（避免一个意图占满上限把别的意图挤掉）。 */
    private static final int MAX_PER_INTENT = 4;

    /** 意图词 → 景区名特征词。 */
    private static final Map<String, List<String>> INTENTS = buildIntents();

    private SemanticIntentExpander() {
    }

    /**
     * 构建意图词典。
     *
     * @return 有序的意图词 → 特征词映射
     */
    private static Map<String, List<String>> buildIntents() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        // 山岳 / 徒步
        map.put("爬山", List.of("山", "峰", "岭", "岳", "峡", "谷", "石林", "森林"));
        map.put("登山", List.of("山", "峰", "岭", "岳", "峡", "谷", "石林", "森林"));
        map.put("徒步", List.of("山", "峰", "谷", "峡", "森林", "道"));
        map.put("爬山涉水", List.of("山", "峰", "峡", "谷", "漂流"));
        // 亲水 / 海洋
        map.put("看海", List.of("海", "岛", "湾", "滩", "礁", "港"));
        map.put("海边", List.of("海", "岛", "湾", "滩", "礁", "港"));
        map.put("海滩", List.of("海滨", "海滩", "岛", "湾", "滩"));
        map.put("海岛", List.of("岛", "屿", "礁", "湾"));
        map.put("湖", List.of("湖", "泊", "水库"));
        map.put("划船", List.of("湖", "漂", "河", "江", "潭"));
        map.put("漂流", List.of("漂", "河", "峡", "谷"));
        // 人文 / 古迹
        map.put("古镇", List.of("古镇", "古城", "古村", "镇", "村"));
        map.put("古城", List.of("古城", "古镇", "城", "楼", "关"));
        map.put("历史", List.of("古", "遗址", "陵", "城墙", "宫", "庙"));
        map.put("文化", List.of("文化", "博物", "纪念", "古", "遗址", "书院"));
        map.put("红色", List.of("革命", "纪念", "旧址", "烈士"));
        map.put("革命", List.of("革命", "纪念", "旧址", "烈士"));
        map.put("乡村", List.of("村", "田园", "农", "梯田", "古村"));
        map.put("田园", List.of("田园", "村", "农", "梯田"));
        // 休闲 / 度假
        map.put("温泉", List.of("温泉", "汤", "泡"));
        map.put("泡汤", List.of("温泉", "汤"));
        map.put("滑雪", List.of("雪", "冰", "滑雪"));
        map.put("冰雪", List.of("雪", "冰", "滑雪"));
        map.put("草原", List.of("草原", "牧", "滩"));
        map.put("瀑布", List.of("瀑布", "瀑", "潭"));
        map.put("溶洞", List.of("洞", "岩", "地下", "溶"));
        map.put("洞穴", List.of("洞", "岩", "地下", "溶"));
        // 亲子 / 动物 / 乐园
        map.put("动物园", List.of("动物", "熊猫", "植物园", "自然保护"));
        map.put("熊猫", List.of("熊猫", "基地", "动物园"));
        map.put("亲子", List.of("乐园", "公园", "动物园", "世界", "海洋", "欢乐"));
        map.put("带娃", List.of("乐园", "公园", "动物园", "世界", "海洋", "欢乐"));
        map.put("小孩", List.of("乐园", "公园", "动物园", "世界", "海洋", "欢乐"));
        map.put("游乐园", List.of("乐园", "欢乐", "世界", "王国", "谷"));
        map.put("乐园", List.of("乐园", "欢乐", "世界", "王国", "谷"));
        // 宗教 / 祈福
        map.put("寺庙", List.of("寺", "庙", "宫", "观", "塔", "佛", "石窟"));
        map.put("祈福", List.of("寺", "庙", "宫", "观", "塔", "佛", "石窟"));
        map.put("拜佛", List.of("寺", "庙", "佛", "石窟", "观音"));
        map.put("道教", List.of("观", "宫", "山", "洞"));
        // 赏花 / 夜景
        map.put("赏花", List.of("花", "梅", "樱", "桃", "杜鹃", "牡丹", "荷"));
        map.put("看花", List.of("花", "梅", "樱", "桃", "杜鹃", "牡丹", "荷"));
        map.put("夜景", List.of("夜", "塔", "广场", "街", "灯"));
        map.put("夜市", List.of("街", "夜", "广场", "古城"));
        return map;
    }

    /**
     * 把口语化关键词扩展成景区名特征词。
     *
     * @param keyword 用户输入
     * @return 去重后的特征词；不是意图词时返回空列表
     */
    public static List<String> expand(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String text = keyword.trim();
        Set<String> terms = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> entry : INTENTS.entrySet()) {
            if (!text.contains(entry.getKey())) {
                continue;
            }
            int taken = 0;
            for (String term : entry.getValue()) {
                if (taken >= MAX_PER_INTENT || terms.size() >= MAX_TERMS) {
                    break;
                }
                if (terms.add(term)) {
                    taken++;
                }
            }
            if (terms.size() >= MAX_TERMS) {
                break;
            }
        }
        if (terms.isEmpty()) {
            return List.of();
        }
        return List.copyOf(new ArrayList<>(terms));
    }
}
