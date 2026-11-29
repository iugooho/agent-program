package com.travelagent.travelplanner.itinerary.application.engine;

/** 导出文件存储端口。本地实现用于单机，MinIO 实现按同一接口挂载。 */
public interface ExportFileStorage {

    /**
     * 写入文件。
     *
     * @param relativePath 相对路径
     * @param content 文件字节
     * @return 存储结果
     */
    StoredFile store(String relativePath, byte[] content);

    /**
     * 读取文件。
     *
     * @param path 存储路径
     * @return 文件字节
     */
    byte[] load(String path);

    /**
     * 删除文件。
     *
     * @param path 存储路径
     * @return true 表示文件已不存在
     */
    boolean delete(String path);
}
