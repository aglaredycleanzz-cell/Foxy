package fox.fadp

class FadpPolicyEngine {

    fun evaluate(
        request: ActionRequest,
        grants: List<DelegationGrant>,
        revokedGrantIds: Set<String> = emptySet()
    ): AuthorizationDecision {
        if (grants.any { it.id.isBlank() } ||
            grants.map { it.id }.distinct().size != grants.size
        ) {
            return AuthorizationDecision.Denied(DenialCode.INVALID_GRANT_ID)
        }

        val grantsById = grants.associateBy { it.id }
        val candidates = grants.filter { grant ->
            grant.delegate == request.actor && grant.scope.covers(request)
        }

        if (candidates.isEmpty()) {
            return AuthorizationDecision.Denied(DenialCode.NO_MATCHING_GRANT)
        }

        val validCandidates = mutableListOf<DelegationGrant>()
        var firstFailure: DenialCode? = null

        for (candidate in candidates) {
            when (val validation = validateChain(
                leaf = candidate,
                grantsById = grantsById,
                request = request,
                revokedGrantIds = revokedGrantIds
            )) {
                is ChainValidation.Valid -> validCandidates += candidate
                is ChainValidation.Invalid -> if (firstFailure == null) {
                    firstFailure = validation.code
                }
            }
        }

        if (validCandidates.isEmpty()) {
            return AuthorizationDecision.Denied(
                firstFailure ?: DenialCode.INVALID_DELEGATION_CHAIN
            )
        }

        val preauthorized = validCandidates.filter { grant ->
            request.risk.ordinal <= grant.maxRisk.ordinal &&
                grant.approvalMode == ApprovalMode.PREAUTHORIZED_WITHIN_SCOPE
        }

        if (preauthorized.isNotEmpty()) {
            return AuthorizationDecision.Permitted(
                selectNarrowest(preauthorized).id
            )
        }

        val selected = selectNarrowest(validCandidates)
        if (request.risk.ordinal > selected.maxRisk.ordinal) {
            return AuthorizationDecision.NeedsApproval(
                grantId = selected.id,
                reason = ApprovalReason.RISK_EXCEEDS_PREAUTHORIZED_LIMIT
            )
        }

        return AuthorizationDecision.NeedsApproval(
            grantId = selected.id,
            reason = ApprovalReason.ACTION_REQUIRES_CONFIRMATION
        )
    }

    private fun validateChain(
        leaf: DelegationGrant,
        grantsById: Map<String, DelegationGrant>,
        request: ActionRequest,
        revokedGrantIds: Set<String>
    ): ChainValidation {
        val visited = mutableSetOf<String>()
        val chain = mutableListOf<DelegationGrant>()
        var current = leaf

        while (true) {
            if (!visited.add(current.id)) {
                return ChainValidation.Invalid(DenialCode.INVALID_DELEGATION_CHAIN)
            }

            if (current.id in revokedGrantIds) {
                return ChainValidation.Invalid(DenialCode.REVOKED_GRANT)
            }

            if (request.at.isBefore(current.validFrom)) {
                return ChainValidation.Invalid(DenialCode.NOT_YET_VALID)
            }

            if (!request.at.isBefore(current.expiresAt)) {
                return ChainValidation.Invalid(DenialCode.EXPIRED_GRANT)
            }

            if (current.taskId != null && current.taskId != request.taskId) {
                return ChainValidation.Invalid(DenialCode.TASK_SCOPE_MISMATCH)
            }

            chain += current
            val parentId = current.parentGrantId ?: break
            val parent = grantsById[parentId]
                ?: return ChainValidation.Invalid(DenialCode.INVALID_DELEGATION_CHAIN)

            if (parent.delegate != current.issuer || !parent.canDelegate) {
                return ChainValidation.Invalid(DenialCode.INVALID_DELEGATION_CHAIN)
            }

            val scopeEscalated =
                !parent.scope.contains(current.scope) ||
                    current.maxRisk.ordinal > parent.maxRisk.ordinal ||
                    current.validFrom.isBefore(parent.validFrom) ||
                    current.expiresAt.isAfter(parent.expiresAt) ||
                    (parent.taskId != null && current.taskId != parent.taskId) ||
                    (
                        parent.approvalMode == ApprovalMode.ASK_EACH_ACTION &&
                            current.approvalMode != ApprovalMode.ASK_EACH_ACTION
                        )

            if (scopeEscalated) {
                return ChainValidation.Invalid(DenialCode.SCOPE_ESCALATION)
            }

            current = parent
        }

        if (chain.last().issuer.kind != ActorKind.USER) {
            return ChainValidation.Invalid(DenialCode.INVALID_DELEGATION_CHAIN)
        }

        return ChainValidation.Valid(chain)
    }

    private fun selectNarrowest(grants: List<DelegationGrant>): DelegationGrant =
        grants.minWith(
            compareBy<DelegationGrant> {
                -(
                    it.scope.resourcePrefixes.maxOfOrNull { prefix ->
                        if (prefix == "*") 0 else prefix.length
                    } ?: 0
                )
            }.thenBy { it.maxRisk.ordinal }
                .thenBy { it.expiresAt }
        )

    private sealed interface ChainValidation {
        data class Valid(val grants: List<DelegationGrant>) : ChainValidation
        data class Invalid(val code: DenialCode) : ChainValidation
    }
}
