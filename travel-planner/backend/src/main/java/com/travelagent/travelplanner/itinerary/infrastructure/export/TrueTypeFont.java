package com.travelagent.travelplanner.itinerary.infrastructure.export;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极小 TrueType 解析器：只为 PDF 嵌入与排版提取必需的表。
 *
 * <p>支持单一 TTF 与 TTC 集合（取第一个 face）。解析 cmap 的 format 4（BMP）与 format 12，
 * 足以覆盖中英文混排；不依赖任何第三方字体库。</p>
 */
final class TrueTypeFont {

    private final byte[] data;
    private final int faceOffset;
    private final Map<String, int[]> tables;
    private final int unitsPerEm;
    private final int numGlyphs;
    private final int numberOfHMetrics;
    private final int ascent;
    private final int descent;
    private final int xMin;
    private final int yMin;
    private final int xMax;
    private final int yMax;
    private final Map<Integer, Integer> cmap;

    private TrueTypeFont(byte[] data, int faceOffset) {
        this.data = data;
        this.faceOffset = faceOffset;
        this.tables = readTables(data, faceOffset);
        int[] head = tables.get("head");
        int[] hhea = tables.get("hhea");
        int[] maxp = tables.get("maxp");
        this.unitsPerEm = u16(head[0] + 18);
        this.xMin = s16(head[0] + 36);
        this.yMin = s16(head[0] + 38);
        this.xMax = s16(head[0] + 40);
        this.yMax = s16(head[0] + 42);
        this.ascent = s16(hhea[0] + 4);
        this.descent = s16(hhea[0] + 6);
        this.numberOfHMetrics = u16(hhea[0] + 34);
        this.numGlyphs = u16(maxp[0] + 4);
        this.cmap = readCmap(tables);
    }

    /**
     * 原始字体文件字节数，用于判断是否值得整份嵌入 PDF。
     *
     * @return 字体文件大小
     */
    int byteSize() {
        return data.length;
    }

    /**
     * 解析字体字节。
     *
     * @param data 字体文件字节
     * @return 字体对象，无法解析时返回 null
     */
    static TrueTypeFont parse(byte[] data) {
        if (data == null || data.length < 12) {
            return null;
        }
        try {
            boolean collection = data[0] == 't' && data[1] == 't' && data[2] == 'c' && data[3] == 'f';
            int offset = 0;
            if (collection) {
                long count = u32(data, 8);
                if (count <= 0) {
                    return null;
                }
                offset = (int) u32(data, 12);
            }
            TrueTypeFont font = new TrueTypeFont(data, offset);
            if (font.unitsPerEm <= 0 || font.numGlyphs <= 0) {
                return null;
            }
            return font;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /**
     * 单位与像素的比值分母。
     *
     * @return unitsPerEm
     */
    int unitsPerEm() {
        return unitsPerEm;
    }

    /**
     * 字形总数。
     *
     * @return 字形数
     */
    int numGlyphs() {
        return numGlyphs;
    }

    /**
     * ascender（字体单位）。
     *
     * @return 上升高度
     */
    int ascent() {
        return ascent;
    }

    /**
     * descender（字体单位，通常为负）。
     *
     * @return 下降高度
     */
    int descent() {
        return descent;
    }

    /**
     * 字形宽度（字体单位）。
     *
     * @param gid 字形 id
     * @return 宽度
     */
    int advanceWidth(int gid) {
        if (numberOfHMetrics <= 0) {
            return unitsPerEm / 2;
        }
        int index = Math.min(Math.max(gid, 0), numGlyphs - 1);
        int metricIndex = Math.min(index, numberOfHMetrics - 1);
        int[] hmtx = tables.get("hmtx");
        return u16(hmtx[0] + metricIndex * 4);
    }

    /**
     * Unicode 码点转字形 id。
     *
     * @param codePoint 码点
     * @return 字形 id，未映射返回 0
     */
    int gidFor(int codePoint) {
        Integer gid = cmap.get(codePoint);
        return gid == null ? 0 : gid;
    }

    /**
     * 文本在给定字号下的宽度（points）。
     *
     * @param text 文本
     * @param fontSize 字号
     * @return 宽度
     */
    float widthOf(String text, float fontSize) {
        long total = 0;
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            total += advanceWidth(gidFor(codePoint));
        }
        return (float) ((double) total * fontSize / unitsPerEm);
    }

    /**
     * 字体包围盒。
     *
     * @return {xMin, yMin, xMax, yMax}
     */
    int[] boundingBox() {
        return new int[] {xMin, yMin, xMax, yMax};
    }

    /**
     * 重建单 face TTF，供 PDF FontFile2 使用（TTC 不能直接嵌入）。
     *
     * @return 单 face 字体字节
     */
    byte[] toSingleFace() {
        List<String> tags = new ArrayList<>(tables.keySet());
        int count = tags.size();
        int maxPow2 = Integer.highestOneBit(count);
        int searchRange = maxPow2 * 16;
        int entrySelector = Integer.numberOfTrailingZeros(maxPow2);
        int rangeShift = count * 16 - searchRange;
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        writeU32(out, u32(data, faceOffset));
        writeU16(out, count);
        writeU16(out, searchRange);
        writeU16(out, entrySelector);
        writeU16(out, rangeShift);
        int headerSize = 12 + count * 16;
        int cursor = headerSize;
        Map<String, Integer> offsets = new LinkedHashMap<>();
        for (String tag : tags) {
            int[] entry = tables.get(tag);
            int length = entry[1];
            offsets.put(tag, cursor);
            out.writeBytes(tag.getBytes(StandardCharsets.US_ASCII));
            writeU32(out, checksum(entry[0], length));
            writeU32(out, cursor);
            writeU32(out, length);
            cursor += (length + 3) & ~3;
        }
        for (String tag : tags) {
            int[] entry = tables.get(tag);
            out.write(data, entry[0], entry[1]);
            int pad = ((entry[1] + 3) & ~3) - entry[1];
            for (int index = 0; index < pad; index++) {
                out.write(0);
            }
        }
        return out.toByteArray();
    }

    private long checksum(int offset, int length) {
        long sum = 0;
        int index = offset;
        int end = offset + length;
        while (index + 4 <= end) {
            sum = (sum + u32(data, index)) & 0xFFFFFFFFL;
            index += 4;
        }
        int remain = end - index;
        if (remain > 0) {
            long last = 0;
            for (int shift = 0; shift < remain; shift++) {
                last |= (long) (data[index + shift] & 0xFF) << (24 - shift * 8);
            }
            sum = (sum + last) & 0xFFFFFFFFL;
        }
        return sum;
    }

    private Map<Integer, Integer> readCmap(Map<String, int[]> tables) {
        int[] entry = tables.get("cmap");
        if (entry == null) {
            return Map.of();
        }
        int base = entry[0];
        int tableCount = u16(base + 2);
        int best = -1;
        int bestRank = -1;
        for (int index = 0; index < tableCount; index++) {
            int record = base + 4 + index * 8;
            int platform = u16(record);
            int encoding = u16(record + 2);
            int offset = base + (int) u32(data, record + 4);
            int format = u16(offset);
            int rank = rank(platform, encoding, format);
            if (rank > bestRank) {
                bestRank = rank;
                best = offset;
            }
        }
        if (best < 0) {
            return Map.of();
        }
        int format = u16(best);
        Map<Integer, Integer> mapping = new HashMap<>();
        if (format == 4) {
            readFormat4(best, mapping);
        } else if (format == 12) {
            readFormat12(best, mapping);
        }
        return mapping;
    }

    private int rank(int platform, int encoding, int format) {
        if (format != 4 && format != 12) {
            return -1;
        }
        if (platform == 3 && encoding == 10 && format == 12) {
            return 5;
        }
        if (platform == 3 && encoding == 1 && format == 4) {
            return 4;
        }
        if (platform == 0 && format == 12) {
            return 3;
        }
        if (platform == 0) {
            return 2;
        }
        return 0;
    }

    private void readFormat4(int offset, Map<Integer, Integer> mapping) {
        int segCount = u16(offset + 6) / 2;
        int endBase = offset + 14;
        int startBase = endBase + segCount * 2 + 2;
        int deltaBase = startBase + segCount * 2;
        int rangeBase = deltaBase + segCount * 2;
        for (int index = 0; index < segCount; index++) {
            int end = u16(endBase + index * 2);
            int start = u16(startBase + index * 2);
            int delta = s16(deltaBase + index * 2);
            int rangeOffset = u16(rangeBase + index * 2);
            if (start > end) {
                continue;
            }
            for (int code = start; code <= end && code != 0xFFFF; code++) {
                int gid;
                if (rangeOffset == 0) {
                    gid = (code + delta) & 0xFFFF;
                } else {
                    int glyphIndex = rangeBase + index * 2 + rangeOffset + (code - start) * 2;
                    if (glyphIndex + 1 >= data.length) {
                        continue;
                    }
                    gid = u16(glyphIndex);
                    if (gid != 0) {
                        gid = (gid + delta) & 0xFFFF;
                    }
                }
                if (gid != 0) {
                    mapping.putIfAbsent(code, gid);
                }
            }
        }
    }

    private void readFormat12(int offset, Map<Integer, Integer> mapping) {
        long groupCount = u32(data, offset + 12);
        int base = offset + 16;
        for (int index = 0; index < groupCount; index++) {
            int record = base + index * 12;
            long start = u32(data, record);
            long end = u32(data, record + 4);
            long startGlyph = u32(data, record + 8);
            for (long code = start; code <= end && code <= 0x10FFFF; code++) {
                mapping.putIfAbsent((int) code, (int) (startGlyph + (code - start)));
            }
        }
    }

    private static Map<String, int[]> readTables(byte[] data, int faceOffset) {
        Map<String, int[]> tables = new LinkedHashMap<>();
        int numTables = u16(data, faceOffset + 4);
        for (int index = 0; index < numTables; index++) {
            int record = faceOffset + 12 + index * 16;
            String tag = new String(data, record, 4, StandardCharsets.US_ASCII);
            int offset = (int) u32(data, record + 8);
            int length = (int) u32(data, record + 12);
            if (offset <= 0 || length <= 0 || offset + length > data.length) {
                continue;
            }
            tables.put(tag, new int[] {offset, length});
        }
        return tables;
    }

    private int u16(int offset) {
        return u16(data, offset);
    }

    private int s16(int offset) {
        return (short) u16(data, offset);
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long u32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 24)
                | ((long) (data[offset + 1] & 0xFF) << 16)
                | ((long) (data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeU32(ByteArrayOutputStream out, long value) {
        out.write((int) ((value >>> 24) & 0xFF));
        out.write((int) ((value >>> 16) & 0xFF));
        out.write((int) ((value >>> 8) & 0xFF));
        out.write((int) (value & 0xFF));
    }
}
