package build.servera.core.servers

import build.servera.core.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** What takes a server's memory, processor and disk, as the dashboard lists it, and what an older installation says of it. */
class ServerTakersTest {
    private val gb = 1_073_741_824L
    private fun node(online: Boolean = true) = Json.api.decodeFromString<ServerNode>(
        """{"id":"${UUID.randomUUID()}","name":"fsn1","status":"online","schedulable":true,"online":$online,"capacity":{"cpus":4,"cpuPercent":50,"memoryBytes":${8 * gb},"memoryUsed":${4 * gb},"diskBytes":${100 * gb},"diskFree":${40 * gb}}}""",
    )
    private fun contents(more: String): ServerContents {
        val of = """"projectId":"${UUID.randomUUID()}","projectName":"shop","environmentId":"${UUID.randomUUID()}","environmentName":"production""""
        val id = UUID.randomUUID()
        return Json.api.decodeFromString(
            """{"reported":true,"services":[{"serviceId":"$id","serviceName":"db","serviceKind":"database",$of,"containers":1,"healthy":1,"state":"healthy","cpuPercent":50,"memoryBytes":$gb,"diskBytes":${2 * gb},"restarts":0}],
            "volumes":[{"id":"${UUID.randomUUID()}","name":"data","mountPath":"/data","usedBytes":${5 * gb},"serviceId":"$id","serviceName":"db",$of}],$more}""",
        )
    }
    private fun names(node: ServerNode, contents: ServerContents, measure: ServerMeasure) = ServerTaker.of(node, contents, measure).map { it.name }

    @Test fun everyContainerByName() {
        val c = contents(""""others":[{"name":"build-1","cpuPercent":1,"memoryBytes":1}],"containers":[{"name":"servera-db","cpuPercent":25,"memoryBytes":${2 * gb},"diskBytes":4096},{"name":"build-1","cpuPercent":1,"memoryBytes":1,"diskBytes":0}]""")
        assertEquals(listOf("servera-db", "db", "build-1", "Outside containers"), names(node(), c, ServerMeasure.Memory))
        assertEquals(gb - 1.0, ServerTaker.of(node(), c, ServerMeasure.Memory).last().amount, 0.0)
        assertEquals(listOf("db", "servera-db", "build-1", "Outside containers"), names(node(), c, ServerMeasure.CPU))
        assertEquals(1.24, ServerTaker.of(node(), c, ServerMeasure.CPU).last().amount, 0.001)
        // Of a server that is away only the names are known.
        assertEquals(listOf("db"), names(node(online = false), c, ServerMeasure.Memory))
    }

    @Test fun whatTakesTheDisk() {
        val c = contents(""""others":[],"containers":[{"name":"servera-db","diskBytes":4096},{"name":"edge","diskBytes":$gb}],"disk":{"images":${20 * gb},"buildCache":0,"system":${3 * gb},"otherVolumes":${gb / 2}}""")
        val list = ServerTaker.of(node(), c, ServerMeasure.Disk)
        // The build cache is empty, and four kilobytes are not worth a row.
        assertEquals(listOf("Images", "db", "Servera’s own data", "db", "edge", "Volumes of other software", "Everything else"), list.map { it.name })
        assertEquals(listOf(null, "shop", null, "shop · outside volumes", "outside volumes", null, null), list.map { it.of })
        assertEquals(ServerTaker.IMAGES, list.first().id)
        assertEquals(28.5 * gb, list.last().amount, 0.0)
        assertEquals(list.size, list.map { it.id }.toSet().size)
    }

    @Test fun anOlderInstallation() {
        val c = contents(""""others":[{"name":"build-1","cpuPercent":100,"memoryBytes":${gb / 2}}]""")
        assertEquals(listOf("db", "Builds and jobs"), names(node(), c, ServerMeasure.Memory))
        assertEquals(listOf("db", "db", "Everything else"), names(node(), c, ServerMeasure.Disk))
    }
}
