package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.engine.ExportFileStorage;
import com.travelagent.travelplanner.itinerary.application.engine.StoredFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 本地磁盘存储实现：把导出文件写到本机目录，供本地开发与测试使用。
 *
 * <p>生产环境可替换为 MinIO 实现，只要实现 {@link ExportFileStorage} 端口即可。相对路径中的目录分隔统一
 * 使用 {@code /}，落盘时转换为平台分隔符。</p>
 */
@Component
public class LocalExportFileStorage implements ExportFileStorage {

    private final Path root;

    /**
     * 创建本地存储。
     *
     * @param rootDirectory 存储根目录，默认写入系统临时目录
     */
    public LocalExportFileStorage(
            @Value("${app.export.storage-dir:${java.io.tmpdir}/travel-planner-exports}") String rootDirectory) {
        this.root = Paths.get(rootDirectory).toAbsolutePath().normalize();
    }

    /**
     * 写入文件。
     *
     * @param relativePath 相对路径
     * @param content 文件字节
     * @return 存储结果
     */
    @Override
    public StoredFile store(String relativePath, byte[] content) {
        Path target = resolve(relativePath);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.EXPORT_RENDER_FAILED, "导出文件写入失败");
        }
        return new StoredFile(relativePath, (long) content.length, sha256(content));
    }

    /**
     * 读取文件。
     *
     * @param relativePath 相对路径
     * @return 文件字节
     */
    @Override
    public byte[] load(String relativePath) {
        Path target = resolve(relativePath);
        try {
            return Files.readAllBytes(target);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND);
        }
    }

    /**
     * 删除文件。
     *
     * @param relativePath 相对路径
     * @return 是否删除成功
     */
    @Override
    public boolean delete(String relativePath) {
        try {
            return Files.deleteIfExists(resolve(relativePath));
        } catch (IOException exception) {
            return false;
        }
    }

    private Path resolve(String relativePath) {
        Path target = root.resolve(relativePath.replace('\\', '/')).normalize();
        if (!target.startsWith(root)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "非法的导出路径");
        }
        return target;
    }

    private String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException exception) {
            return null;
        }
    }
}
