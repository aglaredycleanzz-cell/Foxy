package fox.fadp

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FadpPolicyEngineTest {
    private val engine = FadpPolicyEngine()
    private val now = Instant.parse("2026-12-12T00:00:00Z")
    private val user = Actor("user-1", ActorKind.USER)
    private val core = Actor("fox-core", ActorKind.FOX_CORE)
    private val node = Actor("android-node-1", ActorKind.ANDROID_NODE)

    private fun grant(
        id: String = "root",
        issuer: Actor = user,
        delegate: Actor = core,
        prefixes: Set<String> = setOf("mail/"),
        actions: Set<String> = setOf("read"),
        maxRisk: RiskLevel = RiskLevel.LOW,
        approvalMode: ApprovalMode = ApprovalMode.PREAUTHORIZED_WITHIN_SCOPE,
        canDelegate: Boolean = false,
        taskId: String? = null,
        parentGrantId: String? = null,
        validFrom: Instant = now.minusSeconds(60),
        expiresAt: Instant = now.plusSeconds(3600)
    ) = DelegationGrant(
        id = id,
        issuer = issuer,
        delegate = delegate,
        scope = CapabilityScope("mail", prefixes, actions),
        validFrom = validFrom,
        expiresAt = expiresAt,
        maxRisk = maxRisk,
        approvalMode = approvalMode,
        canDelegate = canDelegate,
        taskId = taskId,
        parentGrantId = parentGrantId
    )

    private fun request(
        actor: Actor = core,
        resource: String = "mail/inbox/123",
        action: String = "read",
        risk: RiskLevel = RiskLevel.LOW,
        taskId: String? = null
    ) = ActionRequest(
        actor = actor,
        connector = "mail",
        resource = resource,
        action = action,
        risk = risk,
        at = now,
        taskId = taskId
    )

    @Test
    fun preauthorizedActionInsideScopeIsPermitted() {
        val result = engine.evaluate(request(), listOf(grant()))
        assertEquals(AuthorizationDecision.Permitted("root"), result)
    }

    @Test
    fun resourcePrefixDoesNotMatchSiblingPath() {
        val result = engine.evaluate(
            request(resource = "mail/inbox-evil/123"),
            listOf(grant(prefixes = setOf("mail/inbox")))
        )
        assertEquals(
            AuthorizationDecision.Denied(DenialCode.NO_MATCHING_GRANT),
            result
        )
    }

    @Test
    fun resourcePrefixMatchesExactResourceAndDescendants() {
        val exact = engine.evaluate(
            request(resource = "mail/inbox"),
            listOf(grant(prefixes = setOf("mail/inbox/")))
        )
        val descendant = engine.evaluate(
            request(resource = "mail/inbox/123"),
            listOf(grant(prefixes = setOf("mail/inbox")))
        )
        assertEquals(AuthorizationDecision.Permitted("root"), exact)
        assertEquals(AuthorizationDecision.Permitted("root"), descendant)
    }

    @Test
    fun perActionGrantRequiresApproval() {
        val result = engine.evaluate(
            request(),
            listOf(grant(approvalMode = ApprovalMode.ASK_EACH_ACTION))
        )
        assertEquals(
            AuthorizationDecision.NeedsApproval(
                "root",
                ApprovalReason.ACTION_REQUIRES_CONFIRMATION
            ),
            result
        )
    }

    @Test
    fun riskAboveGrantLimitRequiresApproval() {
        val result = engine.evaluate(
            request(risk = RiskLevel.HIGH),
            listOf(grant(maxRisk = RiskLevel.MEDIUM))
        )
        assertEquals(
            AuthorizationDecision.NeedsApproval(
                "root",
                ApprovalReason.RISK_EXCEEDS_PREAUTHORIZED_LIMIT
            ),
            result
        )
    }

    @Test
    fun moreSpecificLowRiskGrantDoesNotOverrideBroaderPreauthorization() {
        val broad = grant(
            id = "broad",
            prefixes = setOf("mail/"),
            maxRisk = RiskLevel.HIGH
        )
        val narrow = grant(
            id = "narrow",
            prefixes = setOf("mail/inbox/"),
            maxRisk = RiskLevel.LOW
        )

        val result = engine.evaluate(
            request(risk = RiskLevel.HIGH),
            listOf(narrow, broad)
        )

        assertEquals(AuthorizationDecision.Permitted("broad"), result)
    }

    @Test
    fun expiredGrantIsDenied() {
        val result = engine.evaluate(
            request(),
            listOf(grant(expiresAt = now))
        )
        assertEquals(
            AuthorizationDecision.Denied(DenialCode.EXPIRED_GRANT),
            result
        )
    }

    @Test
    fun revokedParentGrantInvalidatesDelegatedGrant() {
        val root = grant(
            canDelegate = true,
            maxRisk = RiskLevel.HIGH,
            prefixes = setOf("invoices/"),
            actions = setOf("read", "export")
        )
        val child = grant(
            id = "child",
            issuer = core,
            delegate = node,
            prefixes = setOf("invoices/2026/"),
            actions = setOf("read"),
            maxRisk = RiskLevel.LOW,
            canDelegate = false,
            parentGrantId = root.id,
            validFrom = now.minusSeconds(30),
            expiresAt = now.plusSeconds(1800)
        )

        val result = engine.evaluate(
            request(
                actor = node,
                resource = "invoices/2026/january"
            ),
            listOf(root, child),
            revokedGrantIds = setOf(root.id)
        )
        assertEquals(
            AuthorizationDecision.Denied(DenialCode.REVOKED_GRANT),
            result
        )
    }

    @Test
    fun narrowDelegatedScopeIsPermitted() {
        val root = grant(
            canDelegate = true,
            maxRisk = RiskLevel.HIGH,
            prefixes = setOf("invoices/"),
            actions = setOf("read", "export")
        )
        val child = grant(
            id = "child",
            issuer = core,
            delegate = node,
            prefixes = setOf("invoices/2026/"),
            actions = setOf("read"),
            maxRisk = RiskLevel.LOW,
            canDelegate = false,
            parentGrantId = root.id,
            validFrom = now.minusSeconds(30),
            expiresAt = now.plusSeconds(1800)
        )

        val result = engine.evaluate(
            request(
                actor = node,
                resource = "invoices/2026/january"
            ),
            listOf(root, child)
        )
        assertEquals(AuthorizationDecision.Permitted("child"), result)
    }

    @Test
    fun delegationCannotWidenParentResourceScope() {
        val root = grant(
            canDelegate = true,
            maxRisk = RiskLevel.HIGH,
            prefixes = setOf("invoices/"),
            actions = setOf("read")
        )
        val child = grant(
            id = "child",
            issuer = core,
            delegate = node,
            prefixes = setOf("customers/"),
            actions = setOf("read"),
            parentGrantId = root.id,
            validFrom = now.minusSeconds(30),
            expiresAt = now.plusSeconds(1800)
        )

        val result = engine.evaluate(
            request(actor = node, resource = "customers/42"),
            listOf(root, child)
        )
        assertEquals(
            AuthorizationDecision.Denied(DenialCode.SCOPE_ESCALATION),
            result
        )
    }

    @Test
    fun taskBoundGrantCannotBeUsedByAnotherTask() {
        val result = engine.evaluate(
            request(taskId = "task-b"),
            listOf(grant(taskId = "task-a"))
        )
        assertEquals(
            AuthorizationDecision.Denied(DenialCode.TASK_SCOPE_MISMATCH),
            result
        )
    }

    @Test
    fun missingGrantDeniesAction() {
        val result = engine.evaluate(request(), emptyList())
        assertIs<AuthorizationDecision.Denied>(result)
        assertEquals(
            DenialCode.NO_MATCHING_GRANT,
            (result as AuthorizationDecision.Denied).code
        )
    }
}
