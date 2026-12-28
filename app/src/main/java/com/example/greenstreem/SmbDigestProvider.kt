package com.example.greenstreem

/** Use the bundled Bouncy Castle implementations only for jcifs, including on minified Android builds. */
internal class SmbDigestProvider : java.security.Provider("GreenStreemSMB",1.0,"SMB authentication and signing") {
    init {
        putService(object: Service(this,"MessageDigest","MD4",SmbMd4::class.java.name,emptyList(),emptyMap()) {
            override fun newInstance(parameter: Any?): Any = SmbMd4()
        })
        // jcifs uses the same provider for SMB 3.0/3.0.2 signing as for NTLM.
        putService(object: Service(this, "Mac", "AESCMAC",
            org.bouncycastle.jcajce.provider.symmetric.AES.AESCMAC::class.java.name, emptyList(), emptyMap()) {
            override fun newInstance(parameter: Any?) = org.bouncycastle.jcajce.provider.symmetric.AES.AESCMAC()
        })
    }
}
internal class SmbMd4 : java.security.MessageDigest("MD4") {
    private val digest=org.bouncycastle.crypto.digests.MD4Digest()
    override fun engineUpdate(input: Byte) { digest.update(input) }
    override fun engineUpdate(input: ByteArray, offset: Int, len: Int) { digest.update(input,offset,len) }
    override fun engineDigest(): ByteArray = ByteArray(16).also { digest.doFinal(it,0) }
    override fun engineReset() { digest.reset() }
    override fun engineGetDigestLength() = 16
}
