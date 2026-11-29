package com.travelagent.travelplanner.domain.tool.mock;

import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.GeoPoint;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantItem;
import com.travelagent.travelplanner.domain.tool.dto.TransportOption;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 本地演示数据集。
 *
 * <p>工具层在未配置外部数据源时必须仍能跑通全链路，所以这里集中维护一份可直接使用的事实数据。
 * 数据只做演示用途，标签与价格明显标注为"演示"口径，不允许进入生产判断。</p>
 */
public final class MockCatalog {

    /** 演示数据统一来源名。 */
    public static final String SOURCE_NAME = "本地演示数据";

    private static final String DEMO_NOTE = "演示数据，仅用于本地联调";

    private static final List<AttractionSummary> ATTRACTIONS = List.of(
            new AttractionSummary(1L, "西湖", "杭州", "杭州市西湖区龙井路 1 号", "自然风光",
                    List.of("湖景", "免费", "夜景", "适合散步", "亲子"),
                    new BigDecimal("30.247500"), new BigDecimal("120.149600"),
                    BigDecimal.ZERO, new BigDecimal("3.0"), "全天开放，游船 08:00-16:30"),
            new AttractionSummary(2L, "灵隐寺", "杭州", "杭州市西湖区法云弄 1 号", "人文历史",
                    List.of("古寺", "人文", "禅意"),
                    new BigDecimal("30.240800"), new BigDecimal("120.101600"),
                    new BigDecimal("75.00"), new BigDecimal("2.5"), "07:00-18:15"),
            new AttractionSummary(3L, "雷峰塔", "杭州", "杭州市西湖区南山路 15 号", "人文历史",
                    List.of("古塔", "登高", "夜景"),
                    new BigDecimal("30.231700"), new BigDecimal("120.148900"),
                    new BigDecimal("40.00"), new BigDecimal("1.5"), "08:00-20:00"),
            new AttractionSummary(4L, "故宫博物院", "北京", "北京市东城区景山前街 4 号", "人文历史",
                    List.of("世界遗产", "博物馆", "必去"),
                    new BigDecimal("39.916300"), new BigDecimal("116.397200"),
                    new BigDecimal("60.00"), new BigDecimal("4.0"), "08:30-17:00，周一闭馆"),
            new AttractionSummary(5L, "八达岭长城", "北京", "北京市延庆区军都山关沟古道", "自然风光",
                    List.of("登高", "世界遗产", "徒步"),
                    new BigDecimal("40.356400"), new BigDecimal("116.019900"),
                    new BigDecimal("40.00"), new BigDecimal("4.0"), "06:30-19:00"),
            new AttractionSummary(6L, "颐和园", "北京", "北京市海淀区新建宫门路 19 号", "自然风光",
                    List.of("皇家园林", "湖景", "适合散步"),
                    new BigDecimal("39.999900"), new BigDecimal("116.275000"),
                    new BigDecimal("30.00"), new BigDecimal("3.0"), "06:30-18:00"),
            new AttractionSummary(7L, "外滩", "上海", "上海市黄浦区中山东一路", "人文历史",
                    List.of("城市天际线", "免费", "夜景"),
                    new BigDecimal("31.239700"), new BigDecimal("121.490300"),
                    BigDecimal.ZERO, new BigDecimal("1.5"), "全天开放"),
            new AttractionSummary(8L, "上海博物馆", "上海", "上海市黄浦区人民大道 201 号", "人文历史",
                    List.of("博物馆", "免费", "亲子"),
                    new BigDecimal("31.229000"), new BigDecimal("121.475800"),
                    BigDecimal.ZERO, new BigDecimal("2.5"), "09:00-17:00，周一闭馆"),
            new AttractionSummary(9L, "大熊猫繁育研究基地", "成都", "成都市成华区熊猫大道 1375 号", "自然风光",
                    List.of("亲子", "动物", "必去"),
                    new BigDecimal("30.733300"), new BigDecimal("104.146700"),
                    new BigDecimal("55.00"), new BigDecimal("3.0"), "07:30-18:00"),
            new AttractionSummary(10L, "宽窄巷子", "成都", "成都市青羊区同仁路", "人文历史",
                    List.of("老街", "小吃", "免费", "夜景"),
                    new BigDecimal("30.669600"), new BigDecimal("104.057400"),
                    BigDecimal.ZERO, new BigDecimal("2.0"), "全天开放"),
            new AttractionSummary(11L, "秦始皇兵马俑", "西安", "西安市临潼区秦陵北路", "人文历史",
                    List.of("世界遗产", "博物馆", "必去"),
                    new BigDecimal("34.384100"), new BigDecimal("109.278500"),
                    new BigDecimal("120.00"), new BigDecimal("3.5"), "08:30-18:00"),
            new AttractionSummary(12L, "大唐不夜城", "西安", "西安市雁塔区慈恩路", "人文历史",
                    List.of("夜景", "免费", "街区"),
                    new BigDecimal("34.207600"), new BigDecimal("108.964200"),
                    BigDecimal.ZERO, new BigDecimal("2.0"), "全天开放，夜景 19:00 后最佳"));

    private static final List<HotelItem> HOTELS = List.of(
            new HotelItem(101L, "西湖之畔精选酒店", "杭州", "湖滨商圈，步行 5 分钟到湖滨公园",
                    new BigDecimal("680.00"), new BigDecimal("4.72"),
                    List.of("近景区", "含早餐", "停车", "亲子"),
                    new BigDecimal("30.253300"), new BigDecimal("120.161200"),
                    "距西湖断桥 600 米", null),
            new HotelItem(102L, "钱江新城商旅酒店", "杭州", "钱江新城，地铁 4 号线江锦路站 300 米",
                    new BigDecimal("420.00"), new BigDecimal("4.51"),
                    List.of("近地铁", "含早餐", "停车"),
                    new BigDecimal("30.245800"), new BigDecimal("120.211500"),
                    "地铁 4 号线直达", null),
            new HotelItem(103L, "灵隐山居民宿", "杭州", "灵隐景区旁，靠近法云弄",
                    new BigDecimal("560.00"), new BigDecimal("4.63"),
                    List.of("近景区", "亲子", "停车"),
                    new BigDecimal("30.242100"), new BigDecimal("120.103900"),
                    "距灵隐寺 400 米", null),
            new HotelItem(201L, "前门四合院酒店", "北京", "前门大街，步行 15 分钟到天安门广场",
                    new BigDecimal("750.00"), new BigDecimal("4.68"),
                    List.of("近景区", "含早餐", "亲子"),
                    new BigDecimal("39.899400"), new BigDecimal("116.397700"),
                    "距故宫 1.8 公里", null),
            new HotelItem(202L, "国贸商务酒店", "北京", "朝阳区国贸，地铁 1 号线国贸站 200 米",
                    new BigDecimal("880.00"), new BigDecimal("4.55"),
                    List.of("近地铁", "停车", "含早餐"),
                    new BigDecimal("39.908700"), new BigDecimal("116.459100"),
                    "地铁 1 号线直达", null),
            new HotelItem(301L, "外滩景观酒店", "上海", "黄浦区中山东一路，面江景观",
                    new BigDecimal("980.00"), new BigDecimal("4.79"),
                    List.of("近景区", "含早餐", "停车"),
                    new BigDecimal("31.240300"), new BigDecimal("121.489400"),
                    "步行 3 分钟到外滩", null),
            new HotelItem(401L, "宽窄巷子精品客栈", "成都", "青羊区长顺上街，宽窄巷子东侧",
                    new BigDecimal("460.00"), new BigDecimal("4.61"),
                    List.of("近景区", "含早餐", "亲子"),
                    new BigDecimal("30.670200"), new BigDecimal("104.058100"),
                    "距宽窄巷子 200 米", null),
            new HotelItem(501L, "钟楼青年旅舍", "西安", "碑林区钟楼周边，近回民街",
                    new BigDecimal("220.00"), new BigDecimal("4.35"),
                    List.of("近地铁", "停车"),
                    new BigDecimal("34.261500"), new BigDecimal("108.946800"),
                    "地铁 2 号线钟楼站 250 米", null));

    private static final List<RestaurantItem> RESTAURANTS = List.of(
            new RestaurantItem(1001L, "楼外楼（孤山路店）", "杭州", "RESTAURANT",
                    List.of("西湖醋鱼", "东坡肉", "龙井虾仁"), "杭州市西湖区孤山路 30 号",
                    new BigDecimal("30.250800"), new BigDecimal("120.146900"),
                    new BigDecimal("180.00"), new BigDecimal("4.42"),
                    List.of("可选不辣", "堂食")),
            new RestaurantItem(1002L, "知味观（仁和路总店）", "杭州", "RESTAURANT",
                    List.of("小笼包", "猫耳朵", "片儿川"), "杭州市上城区仁和路 83 号",
                    new BigDecimal("30.251900"), new BigDecimal("120.165200"),
                    new BigDecimal("90.00"), new BigDecimal("4.31"),
                    List.of("可选不辣", "素食可选")),
            new RestaurantItem(1003L, "河坊街小吃街", "杭州", "SNACK_STREET",
                    List.of("定胜糕", "葱包桧", "酒酿圆子"), "杭州市上城区河坊街",
                    new BigDecimal("30.241300"), new BigDecimal("120.168700"),
                    new BigDecimal("60.00"), new BigDecimal("4.18"),
                    List.of("可选不辣")),
            new RestaurantItem(2001L, "全聚德（前门店）", "北京", "RESTAURANT",
                    List.of("烤鸭", "芥末鸭掌", "火燎鸭心"), "北京市东城区前门大街 30 号",
                    new BigDecimal("39.899000"), new BigDecimal("116.398600"),
                    new BigDecimal("220.00"), new BigDecimal("4.28"),
                    List.of("可选不辣")),
            new RestaurantItem(2002L, "护国寺小吃（护国寺总店）", "北京", "RESTAURANT",
                    List.of("豆汁", "焦圈", "艾窝窝"), "北京市西城区护国寺大街 93 号",
                    new BigDecimal("39.937200"), new BigDecimal("116.374100"),
                    new BigDecimal("50.00"), new BigDecimal("4.11"),
                    List.of("素食可选")),
            new RestaurantItem(3001L, "老城隍庙小吃广场", "上海", "SNACK_STREET",
                    List.of("南翔小笼", "生煎", "蟹壳黄"), "上海市黄浦区方浜中路 265 号",
                    new BigDecimal("31.227800"), new BigDecimal("121.491700"),
                    new BigDecimal("70.00"), new BigDecimal("4.09"),
                    List.of("可选不辣")),
            new RestaurantItem(4001L, "陈麻婆豆腐（青华路店）", "成都", "RESTAURANT",
                    List.of("麻婆豆腐", "回锅肉", "夫妻肺片"), "成都市青羊区青华路 10 号",
                    new BigDecimal("30.671500"), new BigDecimal("104.036600"),
                    new BigDecimal("85.00"), new BigDecimal("4.47"),
                    List.of("辛辣", "可选不辣")),
            new RestaurantItem(4002L, "钢管厂五区小郡肝串串", "成都", "RESTAURANT",
                    List.of("串串香", "小郡肝"), "成都市武侯区一环路南三段 8 号",
                    new BigDecimal("30.639200"), new BigDecimal("104.060300"),
                    new BigDecimal("75.00"), new BigDecimal("4.39"),
                    List.of("辛辣")),
            new RestaurantItem(5001L, "回民街小吃街", "西安", "SNACK_STREET",
                    List.of("肉夹馍", "biangbiang 面", "羊肉泡馍"), "西安市莲湖区北院门",
                    new BigDecimal("34.264900"), new BigDecimal("108.942300"),
                    new BigDecimal("65.00"), new BigDecimal("4.22"),
                    List.of("清真", "可选择清淡")));

    private static final Map<String, List<String>> TRANSPORT_LINES = new HashMap<>();

    private static final Map<String, Integer> CITY_OFFSET_MINUTES = Map.of(
            "北京", 0, "上海", 90, "杭州", 130, "成都", 210, "西安", 160);

    private MockCatalog() {
    }

    /*
     * 静态初始化：Map.of 最多支持 10 组键值，线路表超过该上限，改用 put 逐条登记。
     */
    static {
        TRANSPORT_LINES.put("北京-上海", List.of("G13", "G17", "MU5101", "CA1501"));
        TRANSPORT_LINES.put("上海-北京", List.of("G14", "G18", "MU5102"));
        TRANSPORT_LINES.put("北京-杭州", List.of("G19", "G33", "CA1702"));
        TRANSPORT_LINES.put("杭州-北京", List.of("G20", "G34"));
        TRANSPORT_LINES.put("上海-杭州", List.of("G7301", "G7307", "D3111"));
        TRANSPORT_LINES.put("杭州-上海", List.of("G7302", "G7308"));
        TRANSPORT_LINES.put("上海-成都", List.of("MU5401", "3U8882", "G1976"));
        TRANSPORT_LINES.put("成都-上海", List.of("MU5402", "3U8881"));
        TRANSPORT_LINES.put("北京-西安", List.of("G87", "G89", "MU2116"));
        TRANSPORT_LINES.put("西安-北京", List.of("G88", "G90"));
        TRANSPORT_LINES.put("成都-西安", List.of("G1701", "D1911"));
        TRANSPORT_LINES.put("西安-成都", List.of("G1702", "D1912"));
    }

    /**
     * 按城市与标签检索演示景点。
     *
     * @param city 城市名
     * @param styles 风格标签，空表示不限
     * @return 命中的景点摘要
     */
    public static List<AttractionSummary> attractions(String city, List<String> styles) {
        return ATTRACTIONS.stream()
                .filter(item -> item.city().equals(city))
                .filter(item -> matchesAny(styles, item.category(), item.tags()))
                .toList();
    }

    /**
     * 按主键取演示景点。
     *
     * @param attractionId 景点主键
     * @return 景点摘要
     */
    public static Optional<AttractionSummary> attraction(long attractionId) {
        return ATTRACTIONS.stream().filter(item -> item.attractionId() == attractionId).findFirst();
    }

    /**
     * 构造景点详情。
     *
     * @param summary 景点摘要
     * @param visitDate 到访日期
     * @return 景点详情
     */
    public static AttractionDetail detail(AttractionSummary summary, LocalDate visitDate) {
        boolean monday = visitDate != null && visitDate.getDayOfWeek().getValue() == 1;
        boolean closedOnMonday = summary.openInfo().contains("周一闭馆");
        boolean reservation = summary.name().contains("故宫") || summary.name().contains("兵马俑")
                || summary.name().contains("博物馆");
        List<String> tips = new ArrayList<>();
        tips.add(DEMO_NOTE);
        if (reservation) {
            tips.add("需提前实名预约，建议出行前 1-7 天在官方渠道确认");
        }
        if (monday && closedOnMonday) {
            tips.add("当日为周一，该景点例行闭馆");
        }
        return new AttractionDetail(
                summary.attractionId(), summary.name(), summary.city(), summary.address(),
                summary.category(), summary.tags(), summary.latitude(), summary.longitude(),
                summary.ticketPrice(), summary.openInfo(), summary.suggestedHours(),
                reservation,
                reservation ? "需提前 1 天在官方小程序实名预约" : null,
                monday && closedOnMonday ? "周一闭馆" : null,
                visitDate, tips);
    }

    /**
     * 按城市与条件检索演示酒店。
     *
     * @param city 城市名
     * @param facilities 必需设施
     * @param maxPrice 每晚预算上限，可为空
     * @return 命中的酒店
     */
    public static List<HotelItem> hotels(String city, List<String> facilities, BigDecimal maxPrice) {
        return HOTELS.stream()
                .filter(item -> item.city().equals(city))
                .filter(item -> item.facilities().containsAll(facilities))
                .filter(item -> maxPrice == null || item.pricePerNight().compareTo(maxPrice) <= 0)
                .toList();
    }

    /**
     * 按条件检索演示餐饮。
     *
     * @param city 城市名
     * @param keyword 招牌菜或名称关键词
     * @param dietary 忌口标签
     * @return 命中的餐饮条目
     */
    public static List<RestaurantItem> restaurants(
            String city, String keyword, List<String> dietary) {
        return RESTAURANTS.stream()
                .filter(item -> item.city().equals(city))
                .filter(item -> keyword.isBlank()
                        || item.name().contains(keyword)
                        || item.signatureDishes().stream().anyMatch(dish -> dish.contains(keyword)))
                .filter(item -> dietary.stream().allMatch(tag -> matchDietary(item, tag)))
                .toList();
    }

    /**
     * 生成演示班次。
     *
     * @param fromCity 出发城市
     * @param toCity 到达城市
     * @param date 出发日期
     * @param type 交通类型过滤，空表示全部
     * @return 班次列表
     */
    public static List<TransportOption> transports(
            String fromCity, String toCity, LocalDate date, String type) {
        List<String> lines = TRANSPORT_LINES.getOrDefault(fromCity + "-" + toCity, List.of());
        Integer baseOffset = CITY_OFFSET_MINUTES.getOrDefault(toCity, 120);
        List<TransportOption> options = new ArrayList<>();
        int index = 0;
        for (String line : lines) {
            String lineType = line.startsWith("G") || line.startsWith("D") ? "RAIL"
                    : line.startsWith("MU") || line.startsWith("CA") || line.startsWith("3U") ? "AIR" : "TRAIN";
            if (!type.isBlank() && !type.equals(lineType)) {
                index++;
                continue;
            }
            LocalDateTime depart = date.atTime(7 + index * 2, 15);
            int duration = "AIR".equals(lineType) ? 150 + baseOffset / 3 : 290 + baseOffset;
            LocalDateTime arrive = depart.plusMinutes(duration);
            BigDecimal price = "AIR".equals(lineType)
                    ? new BigDecimal("1180.00")
                    : new BigDecimal(String.valueOf(553 + index * 60)).setScale(2);
            options.add(new TransportOption(
                    lineType, line,
                    "AIR".equals(lineType) ? "演示航空" : "中国铁路",
                    fromCity + ("AIR".equals(lineType) ? "首都机场" : "南站"),
                    toCity + ("AIR".equals(lineType) ? "虹桥机场" : "东站"),
                    depart, arrive, duration, price,
                    "AIR".equals(lineType) ? "经济舱" : "二等座", 0));
            index++;
        }
        return options;
    }

    /**
     * 演示城市中心坐标。
     *
     * @param city 城市名
     * @return 坐标，未知城市返回空
     */
    public static Optional<GeoPoint> cityCenter(String city) {
        return ATTRACTIONS.stream()
                .filter(item -> item.city().equals(city))
                .findFirst()
                .map(item -> new GeoPoint("city:" + city, city, item.latitude(), item.longitude()));
    }

    private static boolean matchesAny(List<String> styles, String category, List<String> tags) {
        if (styles.isEmpty()) {
            return true;
        }
        return styles.stream().anyMatch(style -> category.contains(style) || tags.contains(style));
    }

    private static boolean matchDietary(RestaurantItem item, String tag) {
        if ("不吃辣".equals(tag)) {
            return !item.dietaryTags().contains("辛辣")
                    || item.dietaryTags().contains("可选不辣");
        }
        if ("清真".equals(tag)) {
            return item.dietaryTags().contains("清真");
        }
        if ("素食".equals(tag)) {
            return item.dietaryTags().contains("素食可选");
        }
        return item.dietaryTags().contains(tag);
    }
}
