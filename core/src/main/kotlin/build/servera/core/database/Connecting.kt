package build.servera.core.database

import build.servera.core.APIClient
import build.servera.core.Service
import build.servera.core.service.parts
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.util.UUID

/** What a template's database speaks, so that its page need not wait to be told. */
fun engineOf(template: String?): String? {
    val name = template.orEmpty().lowercase()
    return when {
        name.startsWith("postgres") -> "postgres"
        name.startsWith("mysql") || name.startsWith("mariadb") -> "mysql"
        name.startsWith("redis") || name.startsWith("valkey") -> "redis"
        name.startsWith("mongo") -> "mongo"
        else -> null
    }
}

/** How the clients of an engine name what they ask for. */
class DatabaseKind private constructor(
    val scheme: String, val port: Int, val user: String, val userKey: String?, val passwordKey: String, val databaseKey: String?,
    /** What the names of its connection variables start with. */
    val prefix: String,
) {
    companion object {
        fun of(service: Service): DatabaseKind? = when (service.template) {
            "postgres" -> DatabaseKind("postgresql", 5432, "postgres", "POSTGRES_USER", "POSTGRES_PASSWORD", "POSTGRES_DB", "DATABASE")
            "mysql", "mariadb" -> DatabaseKind("mysql", 3306, "root", null, "MYSQL_ROOT_PASSWORD", "MYSQL_DATABASE", "MYSQL")
            "redis", "valkey" -> DatabaseKind("redis", 6379, "default", null, "REDIS_PASSWORD", null, "REDIS")
            "mongo" -> DatabaseKind("mongodb", 27017, "mongo", "MONGO_INITDB_ROOT_USERNAME", "MONGO_INITDB_ROOT_PASSWORD", null, "MONGO")
            else -> null
        }

        fun host(service: Service): String = "${service.slug ?: service.name.lowercase()}.servera.internal"
    }
}

/** One way to a database, from its own variables. It holds a password: it is never kept or written anywhere. */
class DatabaseWay(
    val kind: Kind,
    /** Not when the password is sealed: Servera does not give it out then. */
    val url: String?,
    /** What the variables of another service say to get it. A standby has none. */
    val reference: String?,
    val host: String, val port: String, val user: String, val password: String?, val database: String?,
) {
    /** From inside Servera, through its pooler, or from the internet. */
    enum class Kind(val label: String) { Inside("Private"), Pooled("Pooled"), Outside("Public") }

    companion object {
        const val DOTS = "••••••••"

        /** As encodeURIComponent does it: a space is not a plus. */
        private fun quoted(text: String): String {
            val coded = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
            return listOf("%21" to "!", "%7E" to "~", "%27" to "'", "%28" to "(", "%29" to ")").fold(coded) { t, (code, sign) -> t.replace(code, sign) }
        }

        /** The ways that are open now, the private one first. */
        fun all(service: Service, variables: Map<String, String>): List<DatabaseWay> {
            val kind = DatabaseKind.of(service) ?: return emptyList()
            fun value(key: String?) = key?.let { variables[it] }?.ifEmpty { null }
            val user = value(kind.userKey) ?: kind.user
            val password = value(kind.passwordKey)
            val database = value(kind.databaseKey)
            fun way(id: Kind, name: String, host: String, port: String, url: String? = value(name)) = DatabaseWay(
                id, url, if (value(name) != null || service.standbyOf == null) "\${{${service.name}.$name}}" else null, host, port, user, password, database,
            )
            val host = DatabaseKind.host(service)
            // A standby has the database's credentials and no address of its own among its variables.
            val made = password?.let { "${kind.scheme}://${quoted(user)}:${quoted(it)}@$host:${kind.port}${database?.let { name -> "/$name" }.orEmpty()}" }
            val own = way(Kind.Inside, "${kind.prefix}_URL", host, kind.port.toString(), value("${kind.prefix}_URL") ?: made)
            // Not read as a URL: the password stands in it as it is, with whatever it holds.
            val pooled = value("${kind.prefix}_POOL_URL")?.let { parts("""@([^@:/]+):(\d+)(?:/[^@]*)?$""", it) }?.let { way(Kind.Pooled, "${kind.prefix}_POOL_URL", it[1]!!, it[2]!!) }
            val publicHost = value("SERVERA_TCP_PROXY_DOMAIN")
            val publicPort = value("SERVERA_TCP_PROXY_PORT")
            val outside = if (publicHost != null && publicPort != null) way(Kind.Outside, "${kind.prefix}_PUBLIC_URL", publicHost, publicPort) else null
            return listOfNotNull(own, pooled, outside)
        }

        /** The password may hold an @ of its own; the last one ends it. */
        fun masked(url: String): String = parts("""^(\w+://[^:@/]*:)(.+)(@[^@]*)$""", url)?.let { "${it[1]}•••${it[3]}" } ?: url
    }
}

@Serializable private class Resolved(val resolved: Map<String, String>? = null)

/** The variables a database runs with, its password among them: only for whoever asked to see it. */
suspend fun APIClient.databaseVariables(service: UUID, query: Map<String, String>): Map<String, String> = get<Resolved>("/services/$service/variables", query).resolved.orEmpty()
