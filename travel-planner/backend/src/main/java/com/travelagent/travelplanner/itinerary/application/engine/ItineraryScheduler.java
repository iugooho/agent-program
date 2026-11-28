package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.AttractionCandidate;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.TransportPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 行程排期引擎。
 *
 * <p>按开放时间、游玩时长、交通耗时、用餐缓冲、每日强度与回酒店时间组织每日明细，
 * 单次排期只做线性扫描，不做回溯搜索，保证 3 至 7 天线路在毫秒级完成。</p>
 */
@Service
public class ItineraryScheduler {

    private final ItineraryEngineSettings settings;

    /**
     * 创建排期引擎。
     *
     * @param settings 规则参数
     */
    public ItineraryScheduler(ItineraryEngineSettings settings) {
        this.settings = settings;
    }

    /**
     * 生成基础行程，预算一栏留空由预算计算器补齐。
     *
     * @param requirement 需求
     * @param attractions 景点候选
     * @param hotels 住宿候选
     * @param startDate 出发日期，可为 null
     * @return 行程
     */
    public TripItinerary schedule(
            ItineraryRequirement requirement,
            List<AttractionCandidate> attractions,
            List<HotelPlan> hotels,
            LocalDate startDate) {
        List<String> cities = effectiveCities(requirement);
        List<AttractionCandidate> candidates = attractions == null ? List.of() : attractions;
        List<HotelPlan> hotelCandidates = hotels == null ? List.of() : hotels;
        List<TripDayPlan> days = new ArrayList<>();
        List<ItineraryWarning> warnings = new ArrayList<>();
        for (int dayNo = 1; dayNo <= requirement.days(); dayNo++) {
            LocalDate date = startDate == null ? null : startDate.plusDays(dayNo - 1L);
            String city = cityForDay(dayNo, cities, requirement.days());
            String previousCity = dayNo > 1 ? cityForDay(dayNo - 1, cities, requirement.days()) : null;
            days.add(planDay(dayNo, date, city, previousCity, candidates, hotelCandidates, requirement, warnings));
        }
        return new TripItinerary(
                requirement.title() == null || requirement.title().isBlank() ? defaultTitle(cities) : requirement.title(),
                buildSummary(requirement, cities),
                startDate == null ? null : startDate.toString(),
                requirement.days(),
                requirement.travelers(),
                cities,
                days,
                null,
                warnings,
                List.of());
    }

    /**
     * 只对单日重新排时间轴，用于六类增量重算的局部刷新。
     *
     * @param day 单日行程
     * @return 重排后的单日行程
     */
    public TripDayPlan rescheduleDay(TripDayPlan day) {
        List<ItineraryItem> fixedItems = day.items().stream().filter(ItineraryItem::fixed).toList();
        int cursor = Math.max(settings.dayStartMinutes(), latestFixedEnd(fixedItems));
        List<ItineraryItem> flow = new ArrayList<>();
        List<ItineraryItem> result = new ArrayList<>(fixedItems);
        boolean lunchPlaced = day.items().stream()
                .anyMatch(item -> item.type() == ItineraryItemType.MEAL && item.startMinutes() < 15 * 60);
        boolean dinnerPlaced = day.items().stream()
                .anyMatch(item -> item.type() == ItineraryItemType.MEAL && item.startMinutes() >= 15 * 60);
        for (ItineraryItem item : day.items()) {
            if (item.fixed() || item.type() == ItineraryItemType.MEAL) {
                continue;
            }
            int start = pickStart(item, cursor, lunchPlaced);
            int end = start + visitMinutes(item);
            if (end > settings.dayEndMinutes()) {
                int shortened = Math.max(settings.minVisitMinutes(), settings.dayEndMinutes() - start);
                end = start + shortened;
            }
            if (start >= settings.dayEndMinutes()) {
                continue;
            }
            flow.add(item.withTime(ItineraryItem.formatMinutes(start), ItineraryItem.formatMinutes(end)));
            if (start < settings.lunchStartMinutes() + settings.mealMinutes()
                    && end > settings.lunchStartMinutes()) {
                lunchPlaced = true;
            }
            if (end > settings.dinnerStartMinutes()) {
                dinnerPlaced = true;
            }
            cursor = end + settings.transitMinutes();
        }
        result.addAll(flow);
        if (!lunchPlaced) {
            result.add(meal(ItineraryItemType.MEAL, "午餐", settings.lunchStartMinutes(), day.dayNo()));
        }
        if (!dinnerPlaced) {
            result.add(meal(ItineraryItemType.MEAL, "晚餐", settings.dinnerStartMinutes(), day.dayNo()));
        }
        result.sort(Comparator.comparingInt(ItineraryItem::startMinutes));
        return day.withItems(resequence(result, day.dayNo()));
    }

    private TripDayPlan planDay(
            int dayNo,
            LocalDate date,
            String city,
            String previousCity,
            List<AttractionCandidate> candidates,
            List<HotelPlan> hotels,
            ItineraryRequirement requirement,
            List<ItineraryWarning> warnings) {
        List<ItineraryItem> items = new ArrayList<>();
        TransportPlan transport = null;
        int cursor = settings.dayStartMinutes();
        boolean crossCity = previousCity != null && !previousCity.equals(city);
        if (crossCity) {
            int arrive = settings.dayStartMinutes() - 60 + settings.cityTransferMinutes();
            transport = new TransportPlan("高铁", previousCity, city, "08:00",
                    ItineraryItem.formatMinutes(arrive), settings.cityTransferMinutes(),
                    new BigDecimal("320.00"), "跨城交通，建议提前购票");
            items.add(new ItineraryItem(0L, dayNo, 1, ItineraryItemType.TRANSPORT,
                    previousCity + " → " + city, "08:00", ItineraryItem.formatMinutes(arrive),
                    previousCity + "站", new BigDecimal("320.00"), false, "跨城交通"));
            cursor = arrive + 30;
            if (cursor >= settings.dinnerStartMinutes()) {
                warnings.add(ItineraryWarning.warn("CROSS_CITY_LATE", dayNo,
                        "跨城交通到达时间偏晚，当天安排已压缩"));
            }
        }
        List<AttractionCandidate> pool = filterCandidates(candidates, city, requirement.forbiddenItems());
        int maxAttractions = requirement.intensity().maxAttractions();
        int activeMinutes = 0;
        int placed = 0;
        boolean lunchPlaced = false;
        boolean dinnerPlaced = false;
        Set<String> used = new HashSet<>();
        while (placed < maxAttractions && activeMinutes < requirement.intensity().maxActiveMinutes()) {
            AttractionCandidate next = pickNext(pool, used, placed);
            if (next == null) {
                break;
            }
            int visit = next.recommendedMinutes() > 0 ? next.recommendedMinutes() : settings.defaultVisitMinutes();
            int openAt = ItineraryItem.toMinutes(next.openTime());
            int closeAt = ItineraryItem.toMinutes(next.closeTime());
            int lunchStart = settings.lunchStartMinutes();
            int lunchEnd = lunchStart + settings.mealMinutes();
            if (!lunchPlaced && cursor >= lunchEnd) {
                items.add(meal(ItineraryItemType.MEAL, "午餐", lunchStart, dayNo));
                lunchPlaced = true;
            }
            int start = Math.max(cursor, openAt < 0 ? cursor : openAt);
            if (!lunchPlaced && start < lunchEnd && start + visit > lunchStart) {
                items.add(meal(ItineraryItemType.MEAL, "午餐", lunchStart, dayNo));
                lunchPlaced = true;
                start = Math.max(lunchEnd, openAt < 0 ? lunchEnd : openAt);
            }
            int limit = closeAt < 0 ? settings.dayEndMinutes() : Math.min(closeAt, settings.dayEndMinutes());
            int end = start + visit;
            if (end > limit) {
                int shortened = limit - start;
                if (shortened < settings.minVisitMinutes()) {
                    used.add(next.name());
                    continue;
                }
                end = start + shortened;
                warnings.add(ItineraryWarning.info("VISIT_COMPRESSED", dayNo,
                        next.name() + " 游玩时长已压缩至 " + shortened + " 分钟"));
            }
            if (end > settings.dayEndMinutes()) {
                used.add(next.name());
                continue;
            }
            if (!dinnerPlaced && end > settings.dinnerStartMinutes()) {
                items.add(meal(ItineraryItemType.MEAL, "晚餐", settings.dinnerStartMinutes(), dayNo));
                dinnerPlaced = true;
                if (settings.dinnerStartMinutes() + settings.mealMinutes() > end) {
                    end = settings.dinnerStartMinutes() + settings.mealMinutes();
                }
            }
            items.add(new ItineraryItem(0L, dayNo, items.size() + 1, ItineraryItemType.ATTRACTION,
                    next.name(), ItineraryItem.formatMinutes(start), ItineraryItem.formatMinutes(end),
                    next.address(), next.costOrZero(), false, next.category()));
            activeMinutes += end - start;
            placed++;
            used.add(next.name());
            cursor = end + settings.transitMinutes();
        }
        if (!lunchPlaced) {
            items.add(meal(ItineraryItemType.MEAL, "午餐", settings.lunchStartMinutes(), dayNo));
        }
        if (!dinnerPlaced) {
            items.add(meal(ItineraryItemType.MEAL, "晚餐", settings.dinnerStartMinutes(), dayNo));
        }
        HotelPlan hotel = pickHotel(city, hotels);
        items.sort(Comparator.comparingInt(ItineraryItem::startMinutes));
        return new TripDayPlan(
                dayNo,
                date == null ? null : date.toString(),
                city,
                hotel,
                hotelCandidates(city, hotels),
                transport,
                requirement.intensity(),
                resequence(items, dayNo),
                buildDayTips(city, requirement.intensity(), placed));
    }

    private AttractionCandidate pickNext(List<AttractionCandidate> pool, Set<String> used, int placed) {
        for (AttractionCandidate candidate : pool) {
            if (!used.contains(candidate.name())) {
                return candidate;
            }
        }
        return null;
    }

    private int pickStart(ItineraryItem item, int cursor, boolean lunchPlaced) {
        int start = cursor;
        int lunchEnd = settings.lunchStartMinutes() + settings.mealMinutes();
        if (!lunchPlaced && start < lunchEnd && start + visitMinutes(item) > settings.lunchStartMinutes()) {
            start = lunchEnd;
        }
        return start;
    }

    private int visitMinutes(ItineraryItem item) {
        int duration = item.durationMinutes();
        return duration > 0 ? duration : settings.defaultVisitMinutes();
    }

    private int latestFixedEnd(List<ItineraryItem> fixedItems) {
        return fixedItems.stream().mapToInt(ItineraryItem::endMinutes).max().orElse(settings.dayStartMinutes());
    }

    private List<ItineraryItem> resequence(List<ItineraryItem> items, int dayNo) {
        List<ItineraryItem> result = new ArrayList<>(items.size());
        int seq = 1;
        for (ItineraryItem item : items) {
            result.add(item.moveTo(dayNo, seq));
            seq++;
        }
        return List.copyOf(result);
    }

    private ItineraryItem meal(ItineraryItemType type, String title, int startMinutes, int dayNo) {
        int end = startMinutes + settings.mealMinutes();
        return new ItineraryItem(0L, dayNo, 1, type, title,
                ItineraryItem.formatMinutes(startMinutes), ItineraryItem.formatMinutes(end),
                null, settings.defaultMealCost(), false, null);
    }

    private List<AttractionCandidate> filterCandidates(
            List<AttractionCandidate> candidates,
            String city,
            List<String> forbiddenItems) {
        List<String> forbidden = normalizeForbidden(forbiddenItems);
        return candidates.stream()
                .filter(candidate -> candidate.city() == null || candidate.city().equals(city))
                .filter(candidate -> !matchedForbidden(candidate, forbidden))
                .sorted(Comparator.comparing((AttractionCandidate candidate) -> candidate.recommendedMinutes())
                        .reversed())
                .toList();
    }

    private boolean matchedForbidden(AttractionCandidate candidate, List<String> forbidden) {
        if (forbidden.isEmpty()) {
            return false;
        }
        String text = (candidate.name() == null ? "" : candidate.name())
                + (candidate.category() == null ? "" : candidate.category());
        return forbidden.stream().anyMatch(text::contains);
    }

    private List<String> normalizeForbidden(List<String> forbiddenItems) {
        List<String> result = new ArrayList<>();
        for (String item : forbiddenItems) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String normalized = item.trim()
                    .replace("不要", "")
                    .replace("不想", "")
                    .replace("避免", "")
                    .replace("别", "")
                    .replace("，", "")
                    .replace(",", "");
            if (!normalized.isBlank()) {
                result.add(normalized);
            }
        }
        return result;
    }

    private HotelPlan pickHotel(String city, List<HotelPlan> hotels) {
        return hotelCandidates(city, hotels).stream()
                .min(Comparator.comparing(HotelPlan::costOrZero))
                .orElse(new HotelPlan(city + "市中心商务酒店", city + "核心商圈",
                        new BigDecimal("380.00"), null, null, "默认推荐"));
    }

    private List<HotelPlan> hotelCandidates(String city, List<HotelPlan> hotels) {
        List<HotelPlan> matched = hotels.stream()
                .filter(hotel -> !hotel.isEmpty())
                .filter(hotel -> hotel.address() == null || hotel.address().contains(city)
                        || (hotel.name() != null && hotel.name().contains(city)))
                .sorted(Comparator.comparing(HotelPlan::costOrZero))
                .toList();
        if (!matched.isEmpty()) {
            return matched;
        }
        return List.of(new HotelPlan(city + "市中心商务酒店", city + "核心商圈",
                new BigDecimal("380.00"), null, null, "默认推荐"));
    }

    private List<String> effectiveCities(ItineraryRequirement requirement) {
        if (!requirement.destinations().isEmpty()) {
            return requirement.destinations();
        }
        if (requirement.departureCity() != null && !requirement.departureCity().isBlank()) {
            return List.of(requirement.departureCity());
        }
        return List.of("目的地");
    }

    private String cityForDay(int dayNo, List<String> cities, int days) {
        int cityCount = cities.size();
        if (cityCount == 1) {
            return cities.get(0);
        }
        int base = Math.max(days / cityCount, 1);
        int remainder = days - base * cityCount;
        int index = 0;
        int consumed = 0;
        for (int i = 0; i < cityCount; i++) {
            int span = base + (i < remainder ? 1 : 0);
            if (dayNo <= consumed + span) {
                index = i;
                break;
            }
            consumed += span;
            index = i;
        }
        return cities.get(Math.min(index, cityCount - 1));
    }

    private String defaultTitle(List<String> cities) {
        return String.join("·", cities) + "行程";
    }

    private String buildSummary(ItineraryRequirement requirement, List<String> cities) {
        return requirement.days() + " 天 " + requirement.travelers() + " 人，"
                + String.join("、", cities) + "，强度 " + requirement.intensity().name().toLowerCase();
    }

    private String buildDayTips(String city, IntensityLevel intensity, int attractions) {
        String tips = city + "当天安排 " + attractions + " 个景点，节奏"
                + (intensity == IntensityLevel.RELAXED ? "休闲" : intensity == IntensityLevel.INTENSE ? "偏高" : "均衡");
        return tips + "；出发前请确认开放时间与天气。";
    }
}
