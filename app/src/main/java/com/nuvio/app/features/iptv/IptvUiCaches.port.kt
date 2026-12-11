package com.nuvio.app.features.iptv

/** HTPC's screens keep derived snapshots; the TV screens keep theirs in view models, so these only clear. */
internal object IptvScreenDerivedCache { fun clear() = Unit }
internal object IptvStageModelCache { fun clear() = Unit }
internal object IptvWallCache { fun clear() = Unit }

/** A numbered channel in the lineup, with what is on now and next (from HTPC's stage screen). */
internal class IptvStageChannel(val number: Int, val channel: IptvMergedChannel, val now: IptvEpgEntry?, val next: IptvEpgEntry?)
