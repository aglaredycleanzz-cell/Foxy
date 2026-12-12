package fox.fadp

import java.time.Instant

enum class ActorKind {
    USER,
    FOX_CORE,
    SUB_AGENT,
    ANDROID_NODE,
    CONNECTOR
}

data class Actor(
    val id: String,
    val kind: ActorKind
) {
    init {
        require(id.isNotBlank())
    }
}

enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}

enum class ApprovalMode {
    PREAUTHORIZED_WITHIN_SCOPE,
    ASK_EACH_ACTION
}

data class CapabilityScope(
    val connector: String,
    val resourcePrefixes: Set<String>,
    val actions: Set<String>
) {
    init {
        require(connector.isNotBlank())
        require(resourcePrefixes.isNotEmpty())
        require(resourcePrefixes.none { it.isBlank() })
        require(actions.isNotEmpty())
        require(actions.none { it.isBlank() })
    }

    fun covers(request: ActionRequest): Boolean =
        connector == request.connector &&
            request.action in actions &&
            resourcePrefixes.any { prefix -> resourcePrefixMatches(prefix, request.resource) }

    fun contains(other: CapabilityScope): Boolean {
        if (connector != other.connector) return false
        if (!other.actions.all { it in actions }) return false

        return other.resourcePrefixes.all { childPrefix ->
            resourcePrefixes.any { parentPrefix ->
                resourcePrefixContains(parentPrefix, childPrefix)
            }
        }
    }

    private fun resourcePrefixMatches(prefix: String, resource: String): Boolean {
        if (prefix == "*") return true
        val normalizedPrefix = prefix.trimEnd('/')
        return resource == normalizedPrefix ||
            resource.startsWith("$normalizedPrefix/")
    }

    private fun resourcePrefixContains(parent: String, child: String): Boolean {
        if (parent == "*") return true
        if (child == "*") return false
        val normalizedParent = parent.trimEnd('/')
        val normalizedChild = child.trimEnd('/')
        return normalizedChild == normalizedParent ||
            normalizedChild.startsWith("$normalizedParent/")
    }
}

data class DelegationGrant(
    val id: String,
    val issuer: Actor,
    val delegate: Actor,
    val scope: CapabilityScope,
    val validFrom: Instant,
    val expiresAt: Instant,
    val maxRisk: RiskLevel,
    val approvalMode: ApprovalMode,
    val canDelegate: Boolean,
    val taskId: String? = null,
    val parentGrantId: String? = null
) {
    init {
        require(id.isNotBlank())
        require(expiresAt.isAfter(validFrom))
        require(taskId == null || taskId.isNotBlank())
    }
}

data class ActionRequest(
    val actor: Actor,
    val connector: String,
    val resource: String,
    val action: String,
    val risk: RiskLevel,
    val at: Instant,
    val taskId: String? = null
) {
    init {
        require(connector.isNotBlank())
        require(resource.isNotBlank())
        require(action.isNotBlank())
        require(taskId == null || taskId.isNotBlank())
    }
}

enum class DenialCode {
    INVALID_GRANT_ID,
    NO_MATCHING_GRANT,
    REVOKED_GRANT,
    NOT_YET_VALID,
    EXPIRED_GRANT,
    TASK_SCOPE_MISMATCH,
    INVALID_DELEGATION_CHAIN,
    SCOPE_ESCALATION
}

enum class ApprovalReason {
    ACTION_REQUIRES_CONFIRMATION,
    RISK_EXCEEDS_PREAUTHORIZED_LIMIT
}

sealed interface AuthorizationDecision {
    data class Permitted(val grantId: String) : AuthorizationDecision
    data class NeedsApproval(
        val grantId: String,
        val reason: ApprovalReason
    ) : AuthorizationDecision
    data class Denied(val code: DenialCode) : AuthorizationDecision
}
