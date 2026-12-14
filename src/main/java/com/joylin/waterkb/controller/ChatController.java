package com.joylin.waterkb.controller;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.ChatRequest;
import com.joylin.waterkb.dto.ContextWindowUpdateDTO;
import com.joylin.waterkb.dto.chat.ChatSessionCreateDTO;
import com.joylin.waterkb.dto.chat.ChatSessionUpdateDTO;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.service.ChatSessionService;
import com.joylin.waterkb.service.RagChatService;
import com.joylin.waterkb.vo.ChatSessionActionVO;
import com.joylin.waterkb.vo.ContextWindowVO;
import com.joylin.waterkb.vo.chat.ChatVO.HistoryMessageVO;
import com.joylin.waterkb.vo.chat.ChatVO.ModelVO;
import com.joylin.waterkb.vo.chat.ChatVO.SessionItemVO;
import com.joylin.waterkb.vo.chat.ChatVO.ToolVO;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 问答与工具接口。
 */
@RestController
@RequestMapping("/api/chat")
@RequirePermission(Permission.CHAT_USE)
public class ChatController {

    private final RagChatService ragChatService;
    private final ChatSessionService chat;

    public ChatController(RagChatService ragChatService, ChatSessionService chat) {
        this.ragChatService = ragChatService;
        this.chat = chat;
    }

    /**
     * RAG问答。
     */
    @Operation(summary = "RAG问答。")
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestBody @Valid ChatRequest req) {
        final UserContext.CurrentUser principal = UserContext.get();
        return Flux.defer(() -> {
            UserContext.resumeForAsync(principal);
            if (chat.resolveChatModel(req.modelId()) == null) {
                return Flux.just(ServerSentEvent.<String>builder().event("error")
                        .data("所选对话模型不可用（已禁用或未激活），请联系管理员在「模型设置」中启用。")
                        .build());
            }
            return ragChatService.chatStream(req.sessionId(), req.question(), req.parentId(),
                    req.modelId(), req.images(), req.imageNames(), req.displayQuestion());
        }).doFinally(sig -> UserContext.clear())
          .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * 首页推荐问题。
     */
    @Operation(summary = "首页推荐问题。")
    @GetMapping("/suggestions")
    public List<String> suggestions(@RequestParam(required = false, defaultValue = "4") int limit,
                                    @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        return chat.suggestions(limit, refresh);
    }

    /**
     * 会话历史。
     */
    @Operation(summary = "会话历史。")
    @GetMapping("/history")
    public List<HistoryMessageVO> history(@RequestParam String sessionId) {
        return chat.history(sessionId);
    }

    /**
     * 清空会话。
     */
    @Operation(summary = "清空会话。")
    @DeleteMapping("/history")
    public ChatSessionActionVO clear(@RequestParam String sessionId) {
        return chat.clear(sessionId);
    }

    /**
     * 首屏会话清单。
     */
    @Operation(summary = "首屏会话清单。")
    @GetMapping("/bootstrap")
    public List<SessionItemVO> bootstrap() {
        return chat.sessions();
    }

    /**
     * 可选对话模型。
     */
    @Operation(summary = "可选对话模型。")
    @GetMapping("/models")
    public List<ModelVO> chatModels() {
        return chat.chatModels();
    }

    /**
     * 会话清单。
     */
    @Operation(summary = "会话清单。")
    @GetMapping("/sessions")
    public List<SessionItemVO> sessions() {
        return chat.sessions();
    }

    /**
     * 新建会话。
     */
    @Operation(summary = "新建会话。")
    @PostMapping("/sessions")
    public ChatSessionActionVO createSession(@Valid @RequestBody ChatSessionCreateDTO body) {
        return chat.createSession(body);
    }

    /**
     * 刷新会话。
     */
    @Operation(summary = "刷新会话。")
    @PutMapping("/sessions/{sessionId}")
    public ChatSessionActionVO touchSession(@PathVariable String sessionId,
                                            @Valid @RequestBody(required = false) ChatSessionUpdateDTO body) {
        return chat.touchSession(sessionId, body);
    }

    /**
     * 删除会话。
     */
    @Operation(summary = "删除会话。")
    @DeleteMapping("/sessions/{sessionId}")
    public ChatSessionActionVO deleteSession(@PathVariable String sessionId) {
        return chat.deleteSession(sessionId);
    }

    /**
     * 可见工具清单。
     */
    @Operation(summary = "可见工具清单。")
    @GetMapping("/tools")
    public List<ToolVO> tools() {
        return chat.tools();
    }

    /**
     * 当前用户上下文窗口。
     */
    @Operation(summary = "当前用户上下文窗口。")
    @GetMapping("/my-context-window")
    public ContextWindowVO myContextWindow(@RequestParam(required = false) Long modelId) {
        return ragChatService.myContextWindow(modelId);
    }

    /**
     * 保存当前用户上下文窗口。
     */
    @Operation(summary = "保存当前用户上下文窗口。")
    @PutMapping("/my-context-window")
    public ContextWindowVO updateMyContextWindow(@Valid @RequestBody ContextWindowUpdateDTO dto) {
        if (!ragChatService.saveMyContextWindow(dto.modelId(), dto.contextWindow())) {
            throw BizException.badRequest("上下文窗口不在该模型的可选档位内");
        }
        return ragChatService.myContextWindow(dto.modelId());
    }
}
