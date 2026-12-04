package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.mapper.UserStore;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 组织管理服务测试。
 */
class OrgAdminServiceTest {

    private UserStore users;
    private OrgStore orgs;
    private EsIndexService es;
    private ChatSessionStore chatSessions;
    private OrgAdminService service;

    @BeforeEach
    void setUp() {
        users = mock(UserStore.class);
        orgs = mock(OrgStore.class);
        es = mock(EsIndexService.class);
        chatSessions = mock(ChatSessionStore.class);
        service = new OrgAdminService(users, orgs, es, chatSessions,
                mock(OrgMigrationService.class), mock(PlatformTransactionManager.class));
    }

    private UserStore.UserAccount member(String username, String tenant) {
        return new UserStore.UserAccount(username, "hash", List.of("viewer"), tenant, username);
    }

    @DisplayName("组织下还有成员且未指定迁移目标时拒绝删除")
    @Test
    void rejectDeleteWhenOrgHasMembersAndNoTarget() {
        when(users.list()).thenReturn(List.of(member("alice", "org-a")));
        when(es.countByTenant("org-a")).thenReturn(0L);
        when(chatSessions.countByTenant("org-a")).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.deleteOrg("org-a", null));
        assertEquals(true, ex.getMessage().contains("请选择迁移目标"));
    }

    @DisplayName("组织下只有文档时同样拒绝直接删除")
    @Test
    void rejectDeleteWhenOrgHasDocuments() {
        when(users.list()).thenReturn(List.of());
        when(es.countByTenant("org-a")).thenReturn(12L);
        when(chatSessions.countByTenant("org-a")).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.deleteOrg("org-a", ""));
        assertEquals(true, ex.getMessage().contains("12 个知识库分片"));
    }

    @DisplayName("迁移目标不能是自己")
    @Test
    void rejectMigratingToSelf() {
        when(users.list()).thenReturn(List.of(member("alice", "org-a")));
        when(es.countByTenant("org-a")).thenReturn(0L);
        when(chatSessions.countByTenant("org-a")).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.deleteOrg("org-a", "org-a"));
        assertEquals(true, ex.getMessage().contains("不能把数据迁到正在删除的组织"));
    }

    @DisplayName("迁移目标不存在时拒绝")
    @Test
    void rejectMigratingToMissingTarget() {
        when(users.list()).thenReturn(List.of(member("alice", "org-a")));
        when(es.countByTenant("org-a")).thenReturn(0L);
        when(chatSessions.countByTenant("org-a")).thenReturn(0);
        when(orgs.exists("org-b")).thenReturn(false);

        BizException ex = assertThrows(BizException.class, () -> service.deleteOrg("org-a", "org-b"));
        assertEquals(true, ex.getMessage().contains("目标组织不存在"));
    }

    @DisplayName("组织下拉选项直接透传存储层结果")
    @Test
    void orgOptionsDelegatesToStore() {
        OrgVO vo = new OrgVO();
        vo.setKey("org-a");
        vo.setName("甲部门");
        when(orgs.list()).thenReturn(List.of(vo));

        List<OrgVO> out = service.orgOptions();
        assertEquals(1, out.size());
        assertEquals("org-a", out.get(0).getKey());
    }

    @DisplayName("组织清单按子树汇总成员数")
    @Test
    void orgListAggregatesMembersOfSubtree() {
        OrgVO root = new OrgVO();
        root.setKey("org-a");
        root.setName("甲部门");
        OrgVO child = new OrgVO();
        child.setKey("org-a-1");
        child.setName("甲部门一组");

        when(users.list()).thenReturn(List.of(member("alice", "org-a"), member("bob", "org-a-1")));
        when(orgs.list()).thenReturn(List.of(root, child));
        when(orgs.subtreeKeys("org-a")).thenReturn(Set.of("org-a", "org-a-1"));
        when(orgs.subtreeKeys("org-a-1")).thenReturn(Set.of("org-a-1"));
        when(orgs.childCount("org-a")).thenReturn(1);
        when(orgs.childCount("org-a-1")).thenReturn(0);

        List<OrgVO> out = service.orgList();
        assertEquals(2, out.size());
        assertEquals(1, out.get(0).getMembers());
        assertEquals(2, out.get(0).getMembersAll());
        assertEquals(1, out.get(0).getChildren());
        assertEquals(1, out.get(1).getMembersAll());
    }
}
