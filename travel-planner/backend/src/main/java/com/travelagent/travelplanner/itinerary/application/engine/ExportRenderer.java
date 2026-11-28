package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;

/** 单类导出渲染端口，四类实现由 infrastructure 层提供。 */
public interface ExportRenderer {

    /**
     * 获取负责的文件类型。
     *
     * @return 文件类型
     */
    ExportFileType type();

    /**
     * 渲染行程。
     *
     * @param request 渲染请求
     * @return 渲染产物
     */
    RenderedDocument render(ExportRenderRequest request);
}
