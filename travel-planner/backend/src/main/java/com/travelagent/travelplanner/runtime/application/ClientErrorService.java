package com.travelagent.travelplanner.runtime.application;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.runtime.api.ClientErrorRequest;
import com.travelagent.travelplanner.runtime.domain.ClientErrorReport;
import com.travelagent.travelplanner.runtime.infrastructure.persistence.ClientErrorMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 接收浏览器错误：清洗、限流、落库、记日志。
 *
 * <p>落库是为了能按用户和时间回查（「他到底每次进来都炸，还是只有今天」），记日志是为了
 * 出错当下就能在日志里看到，不必去连库。两条路子各管一段时间尺度。</p>
 *
 * <p>限流按「每个用户每分钟多少条」算，超了直接丢弃并记一条采样日志。前端本身已经限过
 * 每分钟 10 条，这里再挡一层是因为前端的限流只活在那个标签页里：用户多开几个页面，
 * 或者把一个死循环错误复制成多份，服务端不能跟着一起放大。</p>
 */
@Service
public class ClientErrorService {

    private static final Logger log = LoggerFactory.getLogger(ClientErrorService.class);

    /** 单个用户每分钟最多收多少条。 */
    static final int PER_MINUTE_LIMIT = 30;

    /** 限流统计窗口。 */
    private static final int WINDOW_MINUTES = 1;

    private final ClientErrorMapper clientErrorMapper;

    /**
     * 构造服务。
     *
     * @param clientErrorMapper 错误落库
     */
    public ClientErrorService(ClientErrorMapper clientErrorMapper) {
        this.clientErrorMapper = clientErrorMapper;
    }

    /**
     * 收下一条浏览器错误。
     *
     * @param userId 报错时的登录用户
     * @param request 前端上报内容
     * @return true 表示已落库，false 表示被限流或内容为空
     */
    public boolean record(long userId, ClientErrorRequest request) {
        ClientErrorReport report = ClientErrorSanitizer.sanitize(request, userId);
        if (report.message().isBlank()) {
            return false;
        }
        long recent = clientErrorMapper.countSince(userId, LocalDateTime.now().minusMinutes(WINDOW_MINUTES));
        if (recent >= PER_MINUTE_LIMIT) {
            log.warn("前端错误上报被限流: userId={}, kind={}, 近{}分钟已有{}条, message={}",
                    userId, report.kind(), WINDOW_MINUTES, recent, abbreviate(report.message()));
            return false;
        }
        clientErrorMapper.insert(report);
        // 只打摘要：完整堆栈在库里，日志里放全文会把一次报错刷成几十行
        log.warn("前端报错: userId={}, kind={}, route={}, message={}",
                userId, report.kind(), report.route(), abbreviate(report.message()));
        return true;
    }

    /** 日志里只留一行能看懂的开头。 */
    private static String abbreviate(String text) {
        String single = text.replace('\n', ' ');
        return single.length() > 200 ? single.substring(0, 200) + "…" : single;
    }
}
