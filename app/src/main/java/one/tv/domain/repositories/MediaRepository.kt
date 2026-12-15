package one.tv.domain.repositories

import one.tv.domain.models.*

interface MediaRepository {
    suspend fun entries(kind:SourceKind):List<Entry>
    suspend fun current(entry:Entry,time:Long):Programme
}
