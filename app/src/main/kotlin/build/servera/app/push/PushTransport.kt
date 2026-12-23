package build.servera.app.push

/**
 * What carries notifications to this phone. The relay speaks to Apple's service only so far, so this build has
 * none; docs/push.md says what the relay needs, and how Firebase Cloud Messaging is put in here: a class that
 * gives its token, and a service that hands what arrives to `PushNotices.arrived`.
 */
interface PushTransport {
    /** The phone's address at the service, as the relay takes it (the fields of POST /v1/grants). Throws when it gives none. */
    suspend fun address(): Map<String, String>

    companion object {
        /** Null: this build of the app has no way to be told. */
        val installed: PushTransport? = null
    }
}
