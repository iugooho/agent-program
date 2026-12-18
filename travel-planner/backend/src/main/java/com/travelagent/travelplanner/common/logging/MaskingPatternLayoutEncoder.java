package com.travelagent.travelplanner.common.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Layout;
import ch.qos.logback.core.encoder.EncoderBase;
import ch.qos.logback.core.pattern.PatternLayoutBase;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 带脱敏的日志编码器：先用 pattern 把事件格式化成一行文本，再抹掉敏感信息，
 * 最后按 UTF-8 写出。
 *
 * <p>为什么不直接把 pattern 配成普通 layout：脱敏必须发生在「整行文本已经拼好之后」，
 * 否则手机号被拆在时间戳和线程名中间时规则匹配不到。所以这里自己接管
 * encode 这一环，在 layout 与字节输出之间插一道 {@link SensitiveDataMasker}。</p>
 *
 * <p>logback.xml 里这样用：</p>
 * <pre>{@code
 * <encoder class="com.travelagent.travelplanner.common.logging.MaskingPatternLayoutEncoder">
 *   <pattern>...</pattern>
 *   <charset>UTF-8</charset>
 * </encoder>
 * }</pre>
 */
public class MaskingPatternLayoutEncoder extends EncoderBase<ILoggingEvent> {

    /** 与 logback.xml 的 &lt;pattern&gt; 对应。 */
    private String pattern;

    /** 与 logback.xml 的 &lt;charset&gt; 对应，默认 UTF-8。 */
    private String charset = StandardCharsets.UTF_8.name();

    private Layout<ILoggingEvent> layout;

    /** 实际使用的字符集，解析失败时退回 UTF-8 而不是让整个应用起不来。 */
    private Charset resolvedCharset = StandardCharsets.UTF_8;

    /**
     * 设置日志格式。
     *
     * @param pattern logback pattern 表达式
     */
    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    /**
     * 设置输出字符集。
     *
     * @param charset 字符集名，如 UTF-8
     */
    public void setCharset(String charset) {
        this.charset = charset;
    }

    @Override
    public void start() {
        try {
            resolvedCharset = Charset.forName(charset);
        } catch (RuntimeException ex) {
            resolvedCharset = StandardCharsets.UTF_8;
            addWarn("无法识别的日志字符集 [" + charset + "]，退回 UTF-8");
        }
        PatternLayoutBase<ILoggingEvent> patternLayout = new ch.qos.logback.classic.PatternLayout();
        patternLayout.setContext(getContext());
        patternLayout.setPattern(pattern);
        patternLayout.start();
        this.layout = patternLayout;
        super.start();
    }

    @Override
    public byte[] headerBytes() {
        return null;
    }

    @Override
    public byte[] encode(ILoggingEvent event) {
        if (layout == null) {
            return new byte[0];
        }
        String formatted;
        try {
            formatted = layout.doLayout(event);
        } catch (RuntimeException ex) {
            // 格式化本身出错时不能把日志这条通道也弄塌，退化成最朴素的一行
            formatted = event.getFormattedMessage();
        }
        if (formatted == null) {
            return new byte[0];
        }
        return SensitiveDataMasker.mask(formatted).getBytes(resolvedCharset);
    }

    @Override
    public byte[] footerBytes() {
        return null;
    }
}
