package com.travelagent.travelplanner.rbac.domain;

/**
 * RBAC 权限点。
 *
 * <p>权限码按「模块键 + 方法名」组织，例如 {@code trip.create} 的模块键是 {@code trip}、
 * 方法名是 {@code create}。界面上的模块名称另外存在 {@code module} 里，便于本地化展示。
 *
 * @param id 权限主键
 * @param parentId 父权限主键
 * @param code 权限编码
 * @param name 权限名称
 * @param module 权限分组
 * @param type 权限类型
 * @param routePath 对应前端路由
 * @param description 权限说明
 * @param status 权限状态
 * @param riskLevel 风险等级
 * @param builtIn 是否内置权限
 */
public record RbacPermission(
        long id,
        Long parentId,
        String code,
        String name,
        String module,
        String type,
        String routePath,
        String description,
        String status,
        String riskLevel,
        boolean builtIn) {

    /** 权限码里的模块键，即最后一个点之前的部分。 */
    public String moduleKey() {
        if (code == null) {
            return "";
        }
        int separator = code.lastIndexOf('.');
        return separator <= 0 ? code : code.substring(0, separator);
    }

    /** 权限码里的方法名，即最后一个点之后的部分。 */
    public String action() {
        if (code == null) {
            return "";
        }
        int separator = code.lastIndexOf('.');
        return separator < 0 ? code : code.substring(separator + 1);
    }
}
