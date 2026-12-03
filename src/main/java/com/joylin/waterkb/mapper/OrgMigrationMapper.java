package com.joylin.waterkb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 组织迁移任务数据访问。
 */
@Mapper
public interface OrgMigrationMapper {

    /**
     * 登记一次待迁移任务。
     */
    int insert(@Param("fromTenant") String fromTenant, @Param("toTenant") String toTenant);

    /**
     * 标记迁移成功。
     */
    int markDone(@Param("fromTenant") String fromTenant, @Param("toTenant") String toTenant,
                 @Param("movedDocs") long movedDocs);

    /**
     * 标记迁移失败。
     */
    int markFailed(@Param("fromTenant") String fromTenant, @Param("toTenant") String toTenant,
                   @Param("error") String error);

    /**
     * 未完成的任务（PENDING/FAILED）。
     */
    List<OrgMigrationRow> listPending();

    /**
     * 最近的任务记录。
     */
    List<OrgMigrationRow> listRecent(@Param("limit") int limit);
}
