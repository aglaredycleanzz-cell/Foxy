package fox.fadp

import java.security.KeyPairGenerator
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrantSignatureServiceTest {
    private val service = GrantSignatureService()
    private val issuer = Actor("user-1", ActorKind.USER)
    private val delegate = Actor("fox-core", ActorKind.FOX_CORE)
    private val keyId = "user-1-key-2026-01"
    private val keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val grant = DelegationGrant(
        id = "grant-001",
        issuer = issuer,
        delegate = delegate,
        scope = CapabilityScope(
            connector = "mail",
            resourcePrefixes = setOf("mail/inbox/", "mail/archive/"),
            actions = setOf("read", "search")
        ),
        validFrom = Instant.parse("2026-12-12T00:00:00Z"),
        expiresAt = Instant.parse("2026-12-13T00:00:00Z"),
        maxRisk = RiskLevel.MEDIUM,
        approvalMode = ApprovalMode.PREAUTHORIZED_WITHIN_SCOPE,
        canDelegate = true,
        taskId = "task-001"
    )

    @Test
    fun signedGrantVerifiesForExpectedIssuerAndKey() {
        val signed = service.sign(grant, keyId, keyPair.private)

        assertTrue(
            service.verify(signed, issuer, keyId, keyPair.public)
        )
    }

    @Test
    fun modifiedGrantScopeInvalidatesSignature() {
        val signed = service.sign(grant, keyId, keyPair.private)
        val modified = signed.copy(
            grant = grant.copy(
                scope = grant.scope.copy(actions = setOf("read", "delete"))
            )
        )

        assertFalse(
            service.verify(modified, issuer, keyId, keyPair.public)
        )
    }

    @Test
    fun differentIssuerIsRejected() {
        val signed = service.sign(grant, keyId, keyPair.private)
        val otherIssuer = Actor("other-user", ActorKind.USER)

        assertFalse(
            service.verify(signed, otherIssuer, keyId, keyPair.public)
        )
    }

    @Test
    fun differentKeyIdIsRejected() {
        val signed = service.sign(grant, keyId, keyPair.private)

        assertFalse(
            service.verify(signed, issuer, "unexpected-key", keyPair.public)
        )
    }

    @Test
    fun differentPublicKeyIsRejected() {
        val signed = service.sign(grant, keyId, keyPair.private)
        val otherKeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

        assertFalse(
            service.verify(signed, issuer, keyId, otherKeyPair.public)
        )
    }

    @Test
    fun signatureDoesNotDependOnSetInsertionOrder() {
        val alternate = grant.copy(
            scope = grant.scope.copy(
                resourcePrefixes = linkedSetOf("mail/archive/", "mail/inbox/"),
                actions = linkedSetOf("search", "read")
            )
        )
        val signed = service.sign(grant, keyId, keyPair.private)

        assertTrue(
            service.verify(
                signed.copy(grant = alternate),
                issuer,
                keyId,
                keyPair.public
            )
        )
    }
}
