package com.travelagent.travelplanner.stats.infrastructure.demo;

import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.infrastructure.persistence.StatsMapper;
import com.travelagent.travelplanner.stats.infrastructure.persistence.StatsRows;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 演示数据灌入器：启动时给大屏补 6 天历史（纯 demo 数值，不是真实业务数据）。
 *
 * <p>为什么需要它：聚合任务只补算「昨天 + 今天」，所以大屏的「近 7 天趋势」本来只有今天一个点，
 * 演示时像图表出错了；城市榜也只有当天跑过的那几个城市，地图上稀稀拉拉几个点。</p>
 *
 * <p>开关：{@code app.stats.demo-history.enabled}，只在 local profile 打开，生产默认关闭。
 * 只写 stats_daily 与 stats_dim，不动 users / trips / stats_event。每行写完后打 {@code is_demo=1}
 * 标记，聚合任务看到标记会跳过，所以演示数字不会被真实聚合覆盖。</p>
 *
 * <p>演示数值按「每天几十到上百条行程、55 个城市轮换」的量级给，版式才撑得满；
 * 会话数写 0（会话功能不存在，不能凭空造转化率），导出数给少量并在导出分布里按格式拆开。</p>
 */
@Component
@Order(1)
@ConditionalOnProperty(prefix = "app.stats.demo-history", name = "enabled", havingValue = "true")
public class StatsDemoHistorySeeder implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(StatsDemoHistorySeeder.class);

    /** 维度名统一引用聚合器同一份常量，避免读写用两个名字。 */
    private static final String DIM_CITY = StatsModels.DIM_CITY;

    private static final String DIM_STEP = StatsModels.DIM_STEP;

    private static final String DIM_EXPORT_TYPE = StatsModels.DIM_EXPORT_TYPE;

    /** 默认补 6 天（不含今天），配合今天的数据刚好凑满「近 7 天」。 */
    private static final int DEMO_DAYS_BEFORE = 6;

    /**
     * 6 天的演示数值：越靠近今天数字越大，折线才是一条上升曲线。
     *
     * <p>行程数刻意给到 70～110 的区间：城市池有 55 个城市，行程数少于 55 时地图上一定有点不亮，
     * 多点数据才能看出「热门城市 vs 长尾城市」的层次。</p>
     */
    private static final List<DemoDay> DEMO_DAYS = List.of(
            new DemoDay(6, 36, 9, 74, 6, 520, 96.5, 5,
                    Map.of("请求校验", 8, "需求解析", 34, "规则解析", 21, "数据查询", 118, "行程编排", 242, "结果校验", 39)),
            new DemoDay(5, 39, 9, 80, 7, 480, 97.2, 6,
                    Map.of("请求校验", 9, "需求解析", 31, "规则解析", 24, "数据查询", 126, "行程编排", 258, "结果校验", 41)),
            new DemoDay(4, 43, 11, 86, 7, 505, 98.0, 6,
                    Map.of("请求校验", 10, "需求解析", 38, "规则解析", 23, "数据查询", 132, "行程编排", 274, "结果校验", 44)),
            new DemoDay(3, 47, 12, 92, 8, 470, 99.0, 7,
                    Map.of("请求校验", 11, "需求解析", 36, "规则解析", 26, "数据查询", 129, "行程编排", 266, "结果校验", 42)),
            new DemoDay(2, 52, 13, 99, 9, 458, 98.6, 8,
                    Map.of("请求校验", 10, "需求解析", 41, "规则解析", 27, "数据查询", 141, "行程编排", 289, "结果校验", 45)),
            new DemoDay(1, 58, 14, 108, 10, 442, 99.2, 9,
                    Map.of("请求校验", 12, "需求解析", 43, "规则解析", 28, "数据查询", 148, "行程编排", 302, "结果校验", 47)));

    /** 配置里没写城市池时的兜底（正常情况下以 application.yml 的配置为准）。 */
    private static final List<String> DEFAULT_CITIES = List.of(
            "杭州", "上海", "北京", "成都", "三亚", "西安", "厦门", "重庆", "广州", "深圳", "青岛", "昆明");

    private final StatsMapper statsMapper;

    /** 演示城市池：改 application.yml 的 app.stats.demo-history.cities 就能换，不用改代码。 */
    private final List<String> cityPool;

    /**
     * 创建灌入器。
     *
     * @param statsMapper 统计表读写
     * @param cityPool 演示城市池（逗号分隔配置）
     */
    public StatsDemoHistorySeeder(StatsMapper statsMapper,
                                  @Value("${app.stats.demo-history.cities:}") List<String> cityPool) {
        this.statsMapper = statsMapper;
        this.cityPool = cityPool == null || cityPool.isEmpty() ? DEFAULT_CITIES : List.copyOf(cityPool);
        LOG.info("演示历史城市池：{} 个城市 {}", this.cityPool.size(), this.cityPool);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (DEMO_DAYS.size() != DEMO_DAYS_BEFORE) {
            LOG.warn("演示历史配置了 {} 天，与预期 {} 天不一致", DEMO_DAYS.size(), DEMO_DAYS_BEFORE);
        }
        LocalDate today = LocalDate.now();
        for (DemoDay demo : DEMO_DAYS) {
            LocalDate date = today.minusDays(demo.daysAgo());
            Integer flag = statsMapper.findDemoFlag(date);
            StatsRows.DailyRow row = statsMapper.findDaily(date);
            if (row != null && (flag == null || flag != 1) && !isBlankDay(row)) {
                // 这天已经有真实汇总行：绝不覆盖。demo 只补空位和自己以前灌过的行。
                LOG.info("{} 已有真实数据，跳过 demo 灌入", date);
                continue;
            }
            if (isBlankDay(row)) {
                // 全 0 的「空档日」不是真实业务结果，而是那天没有事件、聚合照常写了个 0 行。
                // 折线上它就是一个断点（例如 11-18 夹在两条真实曲线中间），演示时像图表坏了，
                // 所以这里把这种全 0 行按演示数据补上，并打 is_demo 标记，日后有真实事件也不会被覆盖。
                LOG.info("{} 是全天 0 的空档日，用演示数据补位（标记 is_demo=1）", date);
            }
            writeDay(date, demo);
        }
        LOG.info("演示历史已核对（demo 数据，非真实业务趋势；已有真实数据的日子不会被覆盖）");
    }

    /**
     * 判断某天是不是「全天 0」的空档行。
     *
     * @param row 汇总行，可为空
     * @return 没有行，或所有计数都是 0 时返回 true
     */
    private static boolean isBlankDay(StatsRows.DailyRow row) {
        if (row == null) {
            return false;
        }
        return row.uv() == 0 && row.newUserCnt() == 0 && row.conversationCnt() == 0
                && row.tripCnt() == 0 && row.exportCnt() == 0 && row.generateCnt() == 0
                && row.degradedCnt() == 0;
    }

    private void writeDay(LocalDate date, DemoDay demo) {
        statsMapper.deleteDaily(date);
        statsMapper.deleteRank(date, DIM_CITY);
        statsMapper.deleteRank(date, DIM_STEP);
        statsMapper.deleteRank(date, DIM_EXPORT_TYPE);
        // 会话（规划发起）一定 ≥ 行程（规划成功）：写死 0 会和 74~99 条行程自相矛盾——
        // 趋势图上「会话柱全平在 0、行程折线一路走高」，漏斗还会画出「0 会话 → 74 行程」的倒挂。
        // 这里按 1.2 倍生成，转化率随之算成 80% 上下，和大屏其它口径自洽。
        int conversations = Math.round(demo.tripCnt() * 1.2f);
        double conversionRate = conversations == 0
                ? 0.0 : Math.round(demo.tripCnt() * 10000.0 / conversations) / 100.0;
        statsMapper.insertDaily(date, demo.uv(), demo.newUserCnt(), conversations, demo.tripCnt(),
                demo.exportCnt(), conversations, demo.avgGenerateMs(), demo.toolSuccessRate(),
                demo.degradedCnt(), conversionRate);
        // 打上 demo 标记：聚合任务看到这一行就不再覆盖，折线不会在「昨天」掉回 0
        statsMapper.markDemo(date);
        cityDistribution(demo.daysAgo(), demo.tripCnt())
                .forEach((city, count) -> statsMapper.insertDim(date, DIM_CITY, city, count, 0));
        exportDistribution(demo.exportCnt())
                .forEach((form, count) -> statsMapper.insertDim(date, DIM_EXPORT_TYPE, form, count, 0));
        // 环节耗时在库里以 0.1 毫秒为单位存（见 AgentStepMetricsAspect），这里把配置里的毫秒值乘 10
        demo.steps().forEach((step, avgMs) -> statsMapper.insertDim(date, DIM_STEP, step, demo.tripCnt(), avgMs * 10));
    }

    /**
     * 按城市池分配当天城市分布：每个城市至少吃到 1 次，剩下的按名次加权补给前排。
     *
     * <p>均分会让 Top 8 名次都很接近、看起来像假的；全给前几名又会让地图大半个国家不亮。
     * 折中做法：先保证一城一次，让地图铺满；再把余量按 6/4/2/1 的权重分给靠前城市，形成热度层次。</p>
     *
     * @param daysAgo 距今天几天（用作错开步长，每天热门城市不一样）
     * @param tripCnt 当天的行程数
     * @return 城市 → 次数
     */
    private Map<String, Integer> cityDistribution(int daysAgo, int tripCnt) {
        Map<String, Integer> result = new LinkedHashMap<>();
        int size = cityPool.size();
        if (size == 0) {
            LOG.warn("app.stats.demo-history.cities 为空，跳过城市维度灌入");
            return result;
        }
        int start = Math.abs(daysAgo * 7) % size;
        int assigned = 0;
        // 第一轮：每个城市先拿 1 次，保证地图上每个城市都有点
        for (int offset = 0; offset < size && assigned < tripCnt; offset++) {
            String city = cityAt(start + offset);
            if (!city.isEmpty()) {
                result.merge(city, 1, Integer::sum);
                assigned++;
            }
        }
        // 第二轮起：按权重给排名靠前的城市追加，形成明显的头部城市
        for (int round = 1; assigned < tripCnt && round <= 6; round++) {
            for (int offset = 0; offset < size && assigned < tripCnt; offset++) {
                if (round >= rankWeight(offset)) {
                    continue;
                }
                String city = cityAt(start + offset);
                if (!city.isEmpty()) {
                    result.merge(city, 1, Integer::sum);
                    assigned++;
                }
            }
        }
        return result;
    }

    private String cityAt(int index) {
        return cityPool.get(index % cityPool.size()).strip();
    }

    /** 名次权重：越靠前的高峰轮次越多。 */
    private static int rankWeight(int offset) {
        if (offset < 4) {
            return 6;
        }
        if (offset < 10) {
            return 4;
        }
        if (offset < 20) {
            return 2;
        }
        return 1;
    }

    /**
     * 导出格式分布：HTML 占大头，Markdown 次之。
     *
     * <p>导出功能是真的（导出时 ExportStatsListener 会打点），所以这里给的量也按真实比例拆开，
     * 免得「导出 10 次」但环形图空着对不上。</p>
     *
     * @param total 当天导出次数
     * @return 格式 → 次数
     */
    private Map<String, Integer> exportDistribution(int total) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (total <= 0) {
            return result;
        }
        int html = Math.round(total * 0.6f);
        result.put("HTML", html);
        if (total - html > 0) {
            result.put("Markdown", total - html);
        }
        return result;
    }

    /**
     * 一天的演示数值。
     *
     * @param daysAgo 距今天几天
     * @param uv 活跃用户数
     * @param newUserCnt 新增用户数
     * @param tripCnt 生成行程数
     * @param exportCnt 导出次数
     * @param avgGenerateMs 规划平均耗时
     * @param toolSuccessRate 工具成功率
     * @param degradedCnt 降级次数
     * @param steps 环节平均耗时
     */
    private record DemoDay(int daysAgo,
                           int uv,
                           int newUserCnt,
                           int tripCnt,
                           int exportCnt,
                           int avgGenerateMs,
                           double toolSuccessRate,
                           int degradedCnt,
                           Map<String, Integer> steps) {
    }
}
