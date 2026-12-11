package com.joylin.waterkb.controller;

import com.joylin.waterkb.mapper.UserMemoryRow;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.UserMemoryService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 用户个人记忆接口：查看、新增、删除自己记住的要求。
 */
@RestController
@RequestMapping("/api/chat/memory")
@RequirePermission(Permission.CHAT_USE)
public class UserMemoryController {

    private final UserMemoryService memories;

    public UserMemoryController(UserMemoryService memories) {
        this.memories = memories;
    }

    /**
     * 我记住的要求列表。
     */
    @Operation(summary = "我记住的要求列表。")
    @GetMapping
    public List<UserMemoryRow> list() {
        return memories.list();
    }

    /**
     * 新增一条记忆。
     */
    @Operation(summary = "新增一条记忆。")
    @PostMapping
    public MemorySaveVO save(@RequestBody MemorySaveDTO body) {
        UserMemoryService.SaveResult result = memories.save(body.content());
        return new MemorySaveVO(result.ok(), result.message());
    }

    /**
     * 修改一条记忆。
     */
    @Operation(summary = "修改一条记忆。")
    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody @Valid MemorySaveDTO body) {
        boolean ok = memories.update(id, body.content());
        return Map.of("success", ok);
    }

    /**
     * 删除一条记忆。
     */
    @Operation(summary = "删除一条记忆。")
    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id) {
        boolean ok = memories.delete(id);
        return Map.of("success", ok);
    }

    /**
     * 新增记忆请求体。
     */
    public record MemorySaveDTO(@NotBlank(message = "内容不能为空") String content) {
    }

    /**
     * 新增记忆响应。
     */
    public record MemorySaveVO(boolean success, String message) {
    }
}
