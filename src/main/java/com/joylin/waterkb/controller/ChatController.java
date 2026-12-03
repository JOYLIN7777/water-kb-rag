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
                    req.modelId(), req.images());
        }).doFinally(sig -> UserContext.clear())
          .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/suggestions")
    public List<String> suggestions(@RequestParam(required = false, defaultValue = "4") int limit,
                                    @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        return chat.suggestions(limit, refresh);
    }

    @GetMapping("/history")
    public List<HistoryMessageVO> history(@RequestParam String sessionId) {
        return chat.history(sessionId);
    }

    @DeleteMapping("/history")
    public ChatSessionActionVO clear(@RequestParam String sessionId) {
        return chat.clear(sessionId);
    }

    @GetMapping("/bootstrap")
    public List<SessionItemVO> bootstrap() {
        return chat.sessions();
    }

    @GetMapping("/models")
    public List<ModelVO> chatModels() {
        return chat.chatModels();
    }

    @GetMapping("/sessions")
    public List<SessionItemVO> sessions() {
        return chat.sessions();
    }

    @PostMapping("/sessions")
    public ChatSessionActionVO createSession(@Valid @RequestBody ChatSessionCreateDTO body) {
        return chat.createSession(body);
    }

    @PutMapping("/sessions/{sessionId}")
    public ChatSessionActionVO touchSession(@PathVariable String sessionId,
                                            @Valid @RequestBody(required = false) ChatSessionUpdateDTO body) {
        return chat.touchSession(sessionId, body);
    }

    @DeleteMapping("/sessions/{sessionId}")
    public ChatSessionActionVO deleteSession(@PathVariable String sessionId) {
        return chat.deleteSession(sessionId);
    }

    @GetMapping("/tools")
    public List<ToolVO> tools() {
        return chat.tools();
    }

    @GetMapping("/my-context-window")
    public ContextWindowVO myContextWindow() {
        return ragChatService.myContextWindow();
    }

    @PutMapping("/my-context-window")
    public ContextWindowVO updateMyContextWindow(@Valid @RequestBody ContextWindowUpdateDTO dto) {
        if (!ragChatService.saveMyContextWindow(dto.contextWindow())) {
            throw BizException.badRequest("上下文窗口不在模型可选档位内");
        }
        return ragChatService.myContextWindow();
    }
}
