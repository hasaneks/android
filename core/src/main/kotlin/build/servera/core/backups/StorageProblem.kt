package build.servera.core.backups

import build.servera.core.service.parts
import build.servera.core.service.without

/** What a storage answers when it does not take a copy, in words a person can act on. */
data class StorageProblem(val summary: String, val fix: String = "") {
    companion object {
        private val known = listOf(
            Triple("does not match the pinned key", "It shows another identity than the one you trusted", "If it was reinstalled or moved, that is why. Otherwise somebody else may be answering for it."),
            Triple("no key found|passphrase protected|cannot decode|private key: ", "The private key cannot be read", "Paste all of it, in OpenSSH or PEM form and without a passphrase."),
            Triple("unable to authenticate", "It refuses this user or password", "Check both. A private key has to be known there first."),
            Triple("no such host|server misbehaving", "There is no server with this name", "Check how it is written."),
            Triple("connection refused", "It refuses the connection", "Check that it is switched on there, and the port."),
            Triple("i/o timeout|deadline exceeded|no route to host|network is unreachable", "It does not answer", "Check the address, and that it lets this server in."),
            Triple("region '[^']*' is wrong; expecting '([^']+)'", "The bucket is in $1", "Enter that as its region."),
            Triple("bucket does not exist|NoSuchBucket", "There is no bucket with this name", "Create it there first, or check its name and region."),
            Triple("access key id you provided does not exist|InvalidAccessKeyId", "It does not know this access key", "Check it, and that it has not been deleted there."),
            Triple("signature we calculated does not match|SignatureDoesNotMatch", "The secret key is not the one of this access key", "Enter it again."),
            Triple("access denied|AccessDenied", "The key may not use this bucket", "It has to read, write, list and delete there."),
            Triple("permission denied", "The user may not write to this folder", "Choose another one under Advanced, or let the user write there."),
            Triple("no space left|quota", "It is full", "Make room there, or keep backups for fewer days."),
            Triple("reduce your request rate|slow ?down|service unavailable|too many requests", "It is too busy right now", ""),
            Triple("HTTP response to HTTPS client", "It does not speak HTTPS", "Turn on Plain HTTP under Advanced if it stands on your own network. The access key then travels in the open."),
            Triple("x509|certificate", "Its certificate is not valid", "Check the address: the certificate has to be for it."),
        )

        /** The known ones; null for an answer nobody has put into words yet. */
        fun of(answer: String): StorageProblem? = known.firstNotNullOfOrNull { (pattern, summary, fix) ->
            parts("(?i)$pattern", answer)?.let { StorageProblem(summary.replace("$1", it.getOrNull(1).orEmpty()), fix) }
        }

        /** The answer itself, without what Servera says before it. */
        fun answer(message: String): String = message.without("(?i)^(the target did not pass the write/read test|could not read the server's host key): ")

        /** It was asked over HTTPS and answered without. */
        fun speaksPlain(answer: String): Boolean = answer.contains("HTTP response to HTTPS client", ignoreCase = true)

        /** An error without the names of the files a storage was asked for: they say nothing to a person. */
        fun withoutFiles(error: String): String =
            error.without("""(?i)^(upload \S+|binlog\.\d+): """).without("""(?i)\b(s3|sftp) (put|get|open) \S+: """).replace(Regex(" {2,}"), " ")

        /** What is wrong, where the storage has not been named: "The storage does not answer". */
        fun fault(answer: String): String =
            of(answer)?.summary?.replace(Regex("^It "), "The storage ")?.replace(Regex("^Its "), "The storage’s ") ?: withoutFiles(answer)

        /** The same with what to do about it. */
        fun reason(answer: String): String = of(answer)?.let { "${fault(answer)}. ${it.fix}".trim() } ?: withoutFiles(answer)
    }
}
