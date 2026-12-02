package com.toeic.identity.entrypoints;

import com.toeic.identity.adapters.security.TokenService;
import com.toeic.identity.data.jdbc.RbacService;
import com.toeic.identity.data.persistence.IdentityUserRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RoleReplacementTest {
 private static final String PATH = "/ms/v1/identity/admin/users/{id}/roles";
 private static final String READ_ROLES = "SELECT role_code FROM identity_user_roles WHERE user_id=?";
 private static final String REMOVE_OTHER_ROLES =
     "DELETE FROM identity_user_roles WHERE user_id=? AND role_code NOT IN ('LEARNER',?)";
 private static final String COUNT_ADMINS = "SELECT COUNT(*) FROM identity_user_roles WHERE role_code='ADMIN'";
 private final UUID admin = UUID.randomUUID();
 private final UUID target = UUID.randomUUID();
 private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
 private final IdentityUserRepository users = mock(IdentityUserRepository.class);
 private final TokenService tokens = new TokenService("test-only-signing-key-at-least-32-chars", new ObjectMapper());
 private MockMvc mvc;

 @BeforeEach
 void setUp() throws Exception {
  var constructor = RbacService.class.getDeclaredConstructor(JdbcTemplate.class);
  constructor.setAccessible(true);
  mvc = MockMvcBuilders.standaloneSetup(
      new IdentityDirectoryController(users, tokens, constructor.newInstance(jdbc))).build();
  when(users.existsById(target)).thenReturn(true);
  when(users.existsById(admin)).thenReturn(true);
 }

 @Test
 void replacingWithLearnerRemovesTeacher() throws Exception {
  var roles = new HashSet<>(Set.of("LEARNER", "TEACHER"));
  when(jdbc.queryForList(READ_ROLES, String.class, target)).thenAnswer(call -> List.copyOf(roles));
  when(jdbc.update(REMOVE_OTHER_ROLES, target, "LEARNER")).thenAnswer(call -> roles.remove("TEACHER") ? 1 : 0);

  replace(target, "{\"role\":\"LEARNER\"}", Set.of("rbac:manage"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.roles.length()").value(1))
      .andExpect(jsonPath("$.roles[0]").value("LEARNER"));
  assertEquals(Set.of("LEARNER"), roles);
  var writes = inOrder(jdbc);
  writes.verify(jdbc).queryForObject("SELECT code FROM identity_roles WHERE code='ADMIN' FOR NO KEY UPDATE", String.class);
  writes.verify(jdbc).update(REMOVE_OTHER_ROLES, target, "LEARNER");
 }

 @Test
 void rejectsEmptyRoleSelection() throws Exception {
  replace(target, "{}", Set.of("rbac:manage")).andExpect(status().isBadRequest());
  verifyNoInteractions(jdbc);
 }

 @Test
 void rejectsAdminDemotingSelfEvenWhenAnotherAdminExists() throws Exception {
  when(jdbc.queryForList(READ_ROLES, String.class, admin)).thenReturn(List.of("ADMIN", "LEARNER"));
  lenient().when(jdbc.queryForObject(COUNT_ADMINS, Long.class)).thenReturn(2L);

  replace(admin, "{\"role\":\"LEARNER\"}", Set.of("rbac:manage")).andExpect(status().isForbidden());
  verify(jdbc, never()).update(REMOVE_OTHER_ROLES, admin, "LEARNER");
 }

 @Test
 void rejectsRemovingTheLastAdminFromAnotherAccount() throws Exception {
  when(jdbc.queryForList(READ_ROLES, String.class, target)).thenReturn(List.of("ADMIN", "LEARNER"));
  when(jdbc.queryForObject(COUNT_ADMINS, Long.class)).thenReturn(1L);

  replace(target, "{\"role\":\"LEARNER\"}", Set.of("rbac:manage")).andExpect(status().isConflict());
  verify(jdbc, never()).update(REMOVE_OTHER_ROLES, target, "LEARNER");
 }

 @Test
 void rejectsAdminTokenWithoutExplicitManagePermission() throws Exception {
  replace(target, "{\"role\":\"LEARNER\"}", Set.of()).andExpect(status().isForbidden());
  verifyNoInteractions(users, jdbc);
 }

 private org.springframework.test.web.servlet.ResultActions replace(UUID id, String body, Set<String> permissions)
     throws Exception {
  return mvc.perform(put(PATH, id)
      .header("Authorization", "Bearer " + tokens.issue(admin, Set.of("ADMIN"), permissions))
      .contentType("application/json").content(body));
 }
}
