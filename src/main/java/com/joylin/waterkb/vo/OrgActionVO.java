package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 组织维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrgActionVO(String message, String key,
                          Integer movedUsers, Long movedDocs, Integer movedSessions) {
}
