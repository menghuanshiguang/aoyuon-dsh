package io.aoyuon.dsh.protocol

import kotlinx.serialization.Serializable

/** Health envelope served by the Android engine host after DSH startup. */
@Serializable
data class EngineHealth(val descriptorHash: String)
