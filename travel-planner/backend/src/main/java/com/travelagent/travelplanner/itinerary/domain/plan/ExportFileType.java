package com.travelagent.travelplanner.itinerary.domain.plan;

/** 导出的文件类型。 */
public enum ExportFileType {
    /** Word 文档。 */
    WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word 行程单"),
    /** PDF 文档。 */
    PDF("pdf", "application/pdf", "PDF 行程单"),
    /** 长图。 */
    IMAGE("png", "image/png", "行程长图"),
    /** 微信长文。 */
    LONGTEXT("md", "text/markdown", "微信长文");

    private final String extension;
    private final String contentType;
    private final String displayName;

    ExportFileType(String extension, String contentType, String displayName) {
        this.extension = extension;
        this.contentType = contentType;
        this.displayName = displayName;
    }

    /**
     * 获取文件扩展名。
     *
     * @return 扩展名，不含点
     */
    public String extension() {
        return extension;
    }

    /**
     * 获取响应内容类型。
     *
     * @return 内容类型
     */
    public String contentType() {
        return contentType;
    }

    /**
     * 获取中文展示名。
     *
     * @return 展示名
     */
    public String displayName() {
        return displayName;
    }
}
