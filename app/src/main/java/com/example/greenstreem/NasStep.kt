package com.example.greenstreem

import jcifs.smb.NtStatus.*
import jcifs.smb.SmbException
import java.net.*

internal enum class NasStep {
    SHARES, FOLDERS, CREATE, WRITE;

    companion object {
        fun validFolder(value:String) = value.length in 1..60 && value.isNotBlank() && value==value.trim() &&
            !value.endsWith('.') && value.none { it.isISOControl() || it in "\\/:*?\"<>|#%" } &&
            !Regex("""(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?""").matches(value)
    }

    fun problem(error: Throwable): Pair<String,String> {
        val causes=generateSequence(error) { it.cause }.take(10).toList()
        val status=causes.filterIsInstance<SmbException>().lastOrNull()?.ntStatus
        when(status) {
            NT_STATUS_LOGON_FAILURE -> return "NAS login rejected" to "The NAS did not accept this SMB sign-in. Check the typed password and account access to file sharing. No folder changes were made by this sign-in. (C000006D)"
            NT_STATUS_WRONG_PASSWORD -> return "NAS password rejected" to "Check the password using Show password before trying again."
            NT_STATUS_NO_SUCH_USER -> return "NAS account not found" to "Check the username on this NAS."
            NT_STATUS_ACCOUNT_LOCKED_OUT, NT_STATUS_ACCOUNT_DISABLED, NT_STATUS_PASSWORD_EXPIRED,
            NT_STATUS_PASSWORD_MUST_CHANGE, NT_STATUS_ACCOUNT_RESTRICTION, NT_STATUS_LOGON_TYPE_NOT_GRANTED ->
                return "NAS account unavailable" to "Check the account status on your NAS before trying again."
            NT_STATUS_BAD_NETWORK_NAME, NT_STATUS_OBJECT_PATH_NOT_FOUND, NT_STATUS_OBJECT_NAME_NOT_FOUND, NT_STATUS_NO_SUCH_FILE ->
                if(this!=SHARES) return "Shared folder not found" to "Enter the existing share name first, for example video. Then choose or create a Recordings folder."
            NT_STATUS_ACCESS_DENIED, NT_STATUS_NETWORK_ACCESS_DENIED ->
                if(this!=SHARES) return "Access denied" to if(this==FOLDERS) "Check that your NAS account can open this shared folder." else "Your account needs permission to create, write and remove files here."
            NT_STATUS_DISK_FULL -> return "NAS storage full" to "Choose another location or make space on your NAS."
        }
        if(causes.any { it is UnknownHostException }) return "NAS name not found" to "Try the local IP address of the NAS. Check that you are on the same network."
        if(causes.any { it is SocketTimeoutException || it is ConnectException || it is NoRouteToHostException })
            return "Cannot reach the NAS" to "Check the address, file sharing (SMB) and whether your VPN allows local devices."
        return when(this) {
            SHARES -> "Couldn't list shared folders" to "No folder has been selected yet. Check the NAS login. If browsing is restricted, enter an existing share name such as video in the optional field."
            FOLDERS -> "Couldn't open the shared folder" to "Check the share name and your NAS account’s access to it."
            CREATE -> "Couldn't create the folder" to "Make sure you can create folders here, or choose another shared folder."
            WRITE -> "Write test failed" to "Check free space and permission to create, write and delete files. Your recording destination has not changed."
        }
    }
}
