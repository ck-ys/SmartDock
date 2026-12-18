package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import io.agentscope.core.agent.RuntimeContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantRuntimeContextEffectiveLevelTest {

    @Test
    void runtimeContextCarriesEffectiveAutoLevel() {
        RuntimeContext ctx = AssistantRuntimeContextResolver.buildRuntimeContext("t-a", 42L, "ask");
        assertThat(ctx.getUserId()).isEqualTo("t:t-a:42");
        assertThat(ctx.get("effectiveAutoLevel", String.class)).isEqualTo("ask");
    }

    @Test
    void effectiveAutoLevelDowngradesWhenTicketExpiredOrCrossTenant() {
        AssistantFullAccessTicketService tickets = mock(AssistantFullAccessTicketService.class);
        when(tickets.check("tk", "t-a", 42L))
            .thenReturn(AssistantFullAccessTicketService.TicketStatus.VALID);
        when(tickets.check("tk", "t-b", 42L))
            .thenReturn(AssistantFullAccessTicketService.TicketStatus.OWNER_MISMATCH);
        when(tickets.check("expired", "t-a", 42L))
            .thenReturn(AssistantFullAccessTicketService.TicketStatus.EXPIRED);
        when(tickets.check("missing", "t-a", 42L))
            .thenReturn(AssistantFullAccessTicketService.TicketStatus.MISSING);

        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("full", "tk", "t-a", 42L, tickets))
            .isEqualTo("full");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("auto", "tk", "t-a", 42L, tickets))
            .isEqualTo("auto");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel(" FULL ", "tk", "t-a", 42L, tickets))
            .isEqualTo("full");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("auto", "tk", "t-b", 42L, tickets))
            .isEqualTo("ask");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("full", "expired", "t-a", 42L, tickets))
            .isEqualTo("ask");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("full", "missing", "t-a", 42L, tickets))
            .isEqualTo("ask");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("full", "tk", "t-a", 42L, null))
            .isEqualTo("ask");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel("always", "tk", "t-a", 42L, tickets))
            .isEqualTo("always");
        assertThat(AssistantRuntimeContextResolver.resolveAutoLevel(null, "tk", "t-a", 42L, tickets))
            .isNull();
        org.mockito.Mockito.verify(tickets).check("expired", "t-a", 42L);
        org.mockito.Mockito.verify(tickets).check("missing", "t-a", 42L);
    }

    @Test
    void scopeSwitchChangesFingerprintAndBothBuildAndCompareUseIt() throws IOException {
        var scope = java.util.Set.of(1L);
        String personal = AssistantModelChoiceHolder.defaultAwareFingerprint(scope, 2L, "sig", "personal");
        String company = AssistantModelChoiceHolder.defaultAwareFingerprint(scope, 2L, "sig", "company");
        assertThat(personal).isNotEqualTo(company);
        assertThat(AssistantModelChoiceHolder.defaultAwareFingerprint(scope, 2L, "sig"))
            .isEqualTo(AssistantModelChoiceHolder.defaultAwareFingerprint(scope, 2L, "sig", "tenant"));
        AssistantModelChoiceHolder.markScopeBuilt("scope-switch-test-thread", personal);
        assertThat(AssistantModelChoiceHolder.needsScopeRebuild("scope-switch-test-thread", personal)).isFalse();
        assertThat(AssistantModelChoiceHolder.needsScopeRebuild("scope-switch-test-thread", company)).isTrue();

        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path resolver = p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java");
            Path factory = p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");
            if (Files.isRegularFile(resolver) && Files.isRegularFile(factory)) {
                String resolverSrc = Files.readString(resolver, StandardCharsets.UTF_8).replaceAll("\\s+", "");
                String factorySrc = Files.readString(factory, StandardCharsets.UTF_8).replaceAll("\\s+", "");
                String call = "defaultAwareFingerprint(sd.scopeIds(),sd.defaultConfigId(),sd.usableSignature(),AssistantSkillHolder.scope(aguiThreadId))";
                assertThat(resolverSrc).contains(call)
                    .doesNotContain("defaultAwareFingerprint(sd.scopeIds(),sd.defaultConfigId(),sd.usableSignature())");
                assertThat(factorySrc).contains(call)
                    .doesNotContain("defaultAwareFingerprint(sd.scopeIds(),sd.defaultConfigId(),sd.usableSignature())");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("scope fingerprint sources not found");
    }

    @Test
    void resolverWiresEffectiveLevelIntoRuntimeContextAndKeepsTicketCheck() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java");
            if (Files.isRegularFile(candidate)) {
                String src = Files.readString(candidate, StandardCharsets.UTF_8);
                assertThat(src).contains("String effectiveAutoLevel = AssistantAutonomyHolder.level(aguiThreadId);");
                assertThat(src).contains("buildRuntimeContext(tenantId, userId, effectiveAutoLevel)");
                assertThat(src).contains(".put(\"effectiveAutoLevel\", effectiveAutoLevel)");
                String compact = src.replaceAll("\\s+", "");
                assertThat(compact).contains(
                    "AssistantAutonomyHolder.set(aguiThreadId,resolveAutoLevel(rawAutoLevel,fullAccessTicket,tenantId,userId,fullAccessTicketService))");
                assertThat(compact).contains("resolveAutoLevel(rawAutoLevel,fullAccessTicket,tenantId,userId,fullAccessTicketService)");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("resolver source not found");
    }

    @Test
    void resolverSetsActiveScopeBeforeScopeFingerprintAndRebuild() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java");
            if (Files.isRegularFile(candidate)) {
                String src = Files.readString(candidate, StandardCharsets.UTF_8);
                int scopeSet = src.indexOf("AssistantSkillHolder.setScope(aguiThreadId, rawActiveScope)");
                int fingerprint = src.indexOf("defaultAwareFingerprint(sd.scopeIds()");
                assertThat(scopeSet).isGreaterThan(0);
                assertThat(scopeSet).isLessThan(fingerprint);
                assertThat(src).contains("input.getForwardedProp(\"activeScope\")");
                assertThat(src).contains("input.getForwardedProp(\"active_scope\")");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("resolver source not found");
    }
}
