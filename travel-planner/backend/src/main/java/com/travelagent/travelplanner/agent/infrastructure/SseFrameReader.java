package com.travelagent.travelplanner.agent.infrastructure;

import java.io.BufferedReader;
import java.io.IOException;

/**
 * SSE 帧读取：从字节流里一次取出一个 {@code data} 载荷。
 *
 * <p>只实现用得到的那一小段协议：</p>
 * <ul>
 *   <li>{@code data:} 可以多行，按 {@code \n} 拼成一个载荷（JSON 被中间件折行时会这样）；</li>
 *   <li>以 {@code :} 开头的是注释（心跳），丢掉；</li>
 *   <li>空行代表帧结束；连续空行不算载荷，跳过。</li>
 * </ul>
 *
 * <p>没实现 {@code event:} / {@code retry:}：Python 侧只发 {@code data}，
 * 事件类型在 JSON 自己的 {@code type} 字段里。</p>
 */
public final class SseFrameReader {

    private SseFrameReader() {
    }

    /**
     * 读取下一个帧的 data 载荷。
     *
     * @param reader SSE 字符流
     * @return 载荷文本；流结束返回 {@code null}
     * @throws IOException 读取失败
     */
    public static String nextData(BufferedReader reader) throws IOException {
        StringBuilder data = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                // 一个空行结束一帧；如果是连续空行（前面没有 data），继续读下一帧
                if (data.length() > 0) {
                    return data.toString();
                }
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            if (line.startsWith("data:")) {
                if (data.length() > 0) {
                    data.append('\n');
                }
                data.append(stripOneSpace(line.substring(5)));
            }
        }
        return data.length() == 0 ? null : data.toString();
    }

    /**
     * SSE 规定冒号后可以有一个空格，只去这一个，别把 JSON 里的缩进吃掉。
     *
     * @param raw 冒号后的原文
     * @return 去掉单个前导空格的结果
     */
    private static String stripOneSpace(String raw) {
        return raw.startsWith(" ") ? raw.substring(1) : raw;
    }
}
