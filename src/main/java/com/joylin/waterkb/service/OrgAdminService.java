package com.joylin.waterkb.service;

import com.joylin.waterkb.common.VoValues;
import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.admin.OrgCreateDTO;
import com.joylin.waterkb.dto.admin.OrgUpdateDTO;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.OrgMigrationRow;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.mapper.UserStore;
import com.joylin.waterkb.vo.OrgActionVO;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织管理：增删改查与删除时的数据迁移。
 */
@Service
public class OrgAdminService {

    private static final Logger log = LoggerFactory.getLogger(OrgAdminService.class);

    private final UserStore users;
    private final OrgStore orgs;
    private final EsIndexService es;
    private final ChatSessionStore chatSessions;
    private final OrgMigrationService orgMigrationService;
    private final PlatformTransactionManager txManager;

    public OrgAdminService(UserStore users, OrgStore orgs, EsIndexService es,
                           ChatSessionStore chatSessions, OrgMigrationService orgMigrationService,
                           PlatformTransactionManager txManager) {
        this.users = users;
        this.orgs = orgs;
        this.es = es;
        this.chatSessions = chatSessions;
        this.orgMigrationService = orgMigrationService;
        this.txManager = txManager;
    }

    /**
     * 组织清单与成员数。
     */
    public List<OrgVO> orgList() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (UserStore.UserAccount u : users.list()) {
            counts.merge(u.tenant() == null ? "default" : u.tenant(), 1, Integer::sum);
        }
        List<OrgVO> out = new ArrayList<>();
        for (OrgVO o : orgs.list()) {
            String key = o.getKey();
            int all = 0;
            for (String k : orgs.subtreeKeys(key)) {
                all += counts.getOrDefault(k, 0);
            }
            o.setMembers(counts.getOrDefault(key, 0));
            o.setMembersAll(all);
            o.setChildren(orgs.childCount(key));
            out.add(o);
        }
        return out;
    }

    /**
     * 组织下拉选项。
     */
    public List<OrgVO> orgOptions() {
        return orgs.list();
    }

    /**
     * 新建组织。
     */
    public OrgActionVO createOrg(OrgCreateDTO body) {
        String key = orgs.create(body.name(), VoValues.str(body.key()), VoValues.str(body.parentKey()));
        return new OrgActionVO("组织已创建", key, null, null, null);
    }

    /**
     * 更新组织。
     */
    public OrgActionVO updateOrg(String key, OrgUpdateDTO body) {
        if (!orgs.rename(key, body.name())) {
            throw BizException.notFound("组织不存在：" + key);
        }
        orgs.setParent(key, VoValues.str(body.parentKey()));
        return new OrgActionVO("组织已更新", key, null, null, null);
    }

    /**
     * 删除组织并迁移数据。
     */
    public OrgActionVO deleteOrg(String key, String moveTo) {
        List<UserStore.UserAccount> members = users.list().stream()
                .filter(u -> key.equals(u.tenant())).toList();
        long docs = es.countByTenant(key);
        int sessions = chatSessions.countByTenant(key);
        String target = moveTo == null ? "" : moveTo.trim();
        boolean moving = !target.isEmpty();

        if (!moving && (!members.isEmpty() || docs > 0 || sessions > 0)) {
            throw BizException.conflict("该组织下还有 " + members.size() + " 个账号、"
                    + docs + " 个知识库分片、" + sessions + " 个会话。请选择迁移目标，连数据一起搬走后再删");
        }
        if (moving) {
            if (target.equals(key)) {
                throw BizException.badRequest("不能把数据迁到正在删除的组织");
            }
            if (!orgs.exists(target)) {
                throw BizException.notFound("目标组织不存在：" + target);
            }
        }

        // 数据库部分：账号/会话迁移 + 删组织，同一事务
        int[] counts = new TransactionTemplate(txManager).execute(status -> {
            int movedUserCount = 0;
            int movedSessionCount = 0;
            if (moving) {
                for (UserStore.UserAccount u : members) {
                    if (users.update(u.username(), u.displayName(), u.groups(), target, u.enabled())) {
                        movedUserCount++;
                    }
                }
                movedSessionCount = chatSessions.migrateTenant(key, target);
            }
            long left = users.list().stream().filter(u -> key.equals(u.tenant())).count();
            orgs.delete(key, (int) left);
            return new int[]{movedUserCount, movedSessionCount};
        });
        int movedUsers = counts == null ? 0 : counts[0];
        int movedSessions = counts == null ? 0 : counts[1];

        // ES 不受数据库事务控制：放到事务提交后执行，失败不回滚已提交的数据库改动
        long movedDocs = 0;
        boolean docMigrationFailed = false;
        if (moving) {
            try {
                movedDocs = orgMigrationService.migrate(key, target);
            } catch (Exception e) {
                docMigrationFailed = true;
                log.error("组织 {} 的文档迁移失败，任务已记录待重放：{}", key, e.getMessage());
            }
        }

        StringBuilder msg = new StringBuilder("组织已删除");
        if (movedUsers + movedDocs + movedSessions > 0) {
            msg.append("，迁到 ").append(target).append("：")
                    .append(movedUsers).append(" 个账号、")
                    .append(movedDocs).append(" 个分片、")
                    .append(movedSessions).append(" 个会话");
        }
        if (docMigrationFailed) {
            msg.append("；知识库文档迁移失败，请稍后重试迁移");
        }
        return new OrgActionVO(msg.toString(), key, movedUsers, movedDocs, movedSessions);
    }

    /**
     * 组织迁移任务记录。
     */
    public List<OrgMigrationRow> migrationTasks(int limit) {
        return orgMigrationService.recent(limit);
    }

    /**
     * 重放未完成的组织迁移任务。
     */
    public int replayMigrations() {
        return orgMigrationService.replayPending();
    }
}
