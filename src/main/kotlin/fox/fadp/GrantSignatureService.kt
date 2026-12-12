package fox.fadp

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.util.Base64

data class SignedGrant(
    val grant: DelegationGrant,
    val keyId: String,
    val signatureBase64: String
) {
    init {
        require(keyId.isNotBlank())
        require(signatureBase64.isNotBlank())
    }
}

class GrantSignatureService {

    fun sign(
        grant: DelegationGrant,
        keyId: String,
        privateKey: PrivateKey
    ): SignedGrant {
        require(keyId.isNotBlank())

        val signer = Signature.getInstance("Ed25519")
        signer.initSign(privateKey)
        signer.update(canonicalBytes(grant, keyId))

        return SignedGrant(
            grant = grant,
            keyId = keyId,
            signatureBase64 = Base64.getEncoder().encodeToString(signer.sign())
        )
    }

    fun verify(
        signedGrant: SignedGrant,
        expectedIssuer: Actor,
        expectedKeyId: String,
        publicKey: PublicKey
    ): Boolean {
        if (signedGrant.grant.issuer != expectedIssuer) return false
        if (signedGrant.keyId != expectedKeyId) return false

        return runCatching {
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(publicKey)
            verifier.update(canonicalBytes(signedGrant.grant, signedGrant.keyId))
            verifier.verify(Base64.getDecoder().decode(signedGrant.signatureBase64))
        }.getOrDefault(false)
    }

    private fun canonicalBytes(
        grant: DelegationGrant,
        keyId: String
    ): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeString("FOXY-FADP-GRANT")
            data.writeInt(1)
            data.writeString(keyId)
            data.writeString(grant.id)
            data.writeActor(grant.issuer)
            data.writeActor(grant.delegate)
            data.writeString(grant.scope.connector)
            data.writeStringSet(grant.scope.resourcePrefixes)
            data.writeStringSet(grant.scope.actions)
            data.writeInstant(grant.validFrom)
            data.writeInstant(grant.expiresAt)
            data.writeString(grant.maxRisk.name)
            data.writeString(grant.approvalMode.name)
            data.writeBoolean(grant.canDelegate)
            data.writeNullableString(grant.taskId)
            data.writeNullableString(grant.parentGrantId)
        }
        return output.toByteArray()
    }

    private fun DataOutputStream.writeActor(actor: Actor) {
        writeString(actor.id)
        writeString(actor.kind.name)
    }

    private fun DataOutputStream.writeStringSet(values: Set<String>) {
        val sorted = values.sorted()
        writeInt(sorted.size)
        sorted.forEach { writeString(it) }
    }

    private fun DataOutputStream.writeInstant(value: java.time.Instant) {
        writeLong(value.epochSecond)
        writeInt(value.nano)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeString(value)
    }

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }
}
