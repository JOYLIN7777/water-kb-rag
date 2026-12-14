package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.ConversationTreeStore;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.model.ModelConfig;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 问答落库与模型信息。
 */
@Service
public class ChatUsageService {

    private final ConversationTreeStore historyStore;
    private final ChatRetrievalService retrieval;
    private final ModelConfigRepository modelConfigRepository;

    public ChatUsageService(ConversationTreeStore historyStore,
                            ChatRetrievalService retrieval,
                            ModelConfigRepository modelConfigRepository) {
        this.historyStore = historyStore;
        this.retrieval = retrieval;
        this.modelConfigRepository = modelConfigRepository;
    }

    /**
     * 本次使用的对话模型名。
     */
    public String activeChatModelName(Long modelId) {
        try {
            ModelConfig config = modelId == null
                    ? modelConfigRepository.findActive("CHAT")
                    : modelConfigRepository.findById(modelId);
            return config == null || config.getModel() == null ? "unknown" : config.getModel();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * 落库一轮问答。
     */
    public Map<String, Object> appendExchange(String sessionId, String tenant, String user, String parentId,
                                              String question, String answer,
                                              List<Document> hits, Map<String, Object> usage) {
        return appendExchange(sessionId, tenant, user, parentId, question, answer, hits, usage, null);
    }

    /**
     * 落库一轮问答（带本轮图片文件名，供历史恢复精确定位附件）。
     */
    public Map<String, Object> appendExchange(String sessionId, String tenant, String user, String parentId,
                                              String question, String answer,
                                              List<Document> hits, Map<String, Object> usage,
                                              List<String> images) {
        String parent = parentId == null || parentId.isBlank()
                ? historyStore.head(sessionId, tenant, user) : parentId;
        if (parent == null || parent.isBlank()) {
            parent = ConversationTreeStore.ROOT;
        }
        String userNode = historyStore.append(sessionId, tenant, user, parent, "user", question,
                null, null, null, images);
        String answerNode = historyStore.append(sessionId, tenant, user, userNode, "assistant", answer,
                retrieval.toSourceMaps(hits), null, usage);
        Map<String, Object> ids = new LinkedHashMap<>();
        ids.put("questionId", userNode);
        ids.put("answerId", answerNode);
        ids.put("parentId", parent);
        return ids;
    }
}
