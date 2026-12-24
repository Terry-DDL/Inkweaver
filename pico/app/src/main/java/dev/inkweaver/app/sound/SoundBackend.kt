package dev.inkweaver.app.sound

import android.util.Log
import com.pico.spatial.core.ecs.AmbientAudioComponent
import com.pico.spatial.core.ecs.ChannelAudioComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.audio.AmbientOrientationMode
import com.pico.spatial.core.ecs.audio.AudioGroupResourcePlayMode
import com.pico.spatial.core.ecs.audio.AudioInterpolatorType
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioAsset
import com.pico.spatial.core.ecs.resource.AudioGroupResource
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.paint.PaintedBatchRenderer

private const val TAG = "InkweaverSound"

/** Thin handle over a loaded SDK audio resource or group so unit tests run without native calls. */
internal interface SoundAssetHandle {
    val label: String
    fun close()
}

/** Thin handle over an SDK `AudioPlayerController`. */
internal interface SoundControllerHandle {
    val isPlaying: Boolean
    val volume: Float
    fun setLoop(loop: Boolean)
    fun setVolume(volume: Float)
    fun setPlaybackSpeed(speed: Float) {}
    fun fade(targetVolume: Float, durationMs: Long)
    fun play()
    fun pause()
    fun resume()
    fun stop()
    fun close()
}

/** Thin handle over a sound-emitting SDK entity. */
internal interface SoundEntityHandle {
    fun setPosition(pos: Vec3)
    fun setComponentVolume(volume: Float)
    fun prepare(asset: SoundAssetHandle): SoundControllerHandle?
    fun destroy()
}

/** Abstracts all PICO Spatial SDK audio calls so [WorldSound] stays testable on the JVM. */
internal interface SoundBackend {
    fun loadAsset(name: String, assetPath: String): SoundAssetHandle
    fun createGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle
    fun createAmbientEntity(name: String): SoundEntityHandle
    fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle
    fun createEventEntity(name: String): SoundEntityHandle
    fun setAttachCallbacks(addStageChild: (Entity) -> Unit, addWorldChild: (Entity) -> Unit) {}
    fun attachToStage(entity: SoundEntityHandle) {}
    fun attachToWorld(entity: SoundEntityHandle) {}
    fun logInfo(message: String)
    fun logWarn(message: String)
}

/** PICO Spatial SDK implementation of [SoundBackend]. Nothing outside `sound/` imports SDK audio. */
internal class PicoSoundBackend : SoundBackend {
    private var addStage: ((Entity) -> Unit)? = null
    private var addWorld: ((Entity) -> Unit)? = null

    override fun setAttachCallbacks(addStageChild: (Entity) -> Unit, addWorldChild: (Entity) -> Unit) {
        addStage = addStageChild
        addWorld = addWorldChild
    }

    override fun loadAsset(name: String, assetPath: String): SoundAssetHandle {
        val res = AudioResource.load(name = name, path = assetPath, loadType = LoadType.FROM_ASSETS)
        return PicoAssetHandle(name, res)
    }

    override fun createGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle {
        val resources = members.mapNotNull { (it as? PicoAssetHandle)?.asset as? AudioResource }
        val group = AudioGroupResource(name, resources, AudioGroupResourcePlayMode.RANDOM)
        return PicoAssetHandle(name, group)
    }

    override fun createAmbientEntity(name: String): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            components[AmbientAudioComponent::class.java] = AmbientAudioComponent(
                volume = 1f,
                ambientOrientationMode = AmbientOrientationMode.ORIENTATION_ONLY,
            )
        }
        return PicoEntityHandle(entity, isPoint = false)
    }

    override fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            PaintedBatchRenderer.setTransform(this, pos = Vector3(pos.x, pos.y, pos.z))
            components[ObjectAudioComponent::class.java] = ObjectAudioComponent(
                volume = gain.coerceIn(0f, 1f),
                directivity = Directivity(
                    pattern = SoundTuning.POINT_DIRECTIVITY_PATTERN,
                    sharpness = SoundTuning.POINT_DIRECTIVITY_SHARPNESS,
                ),
                distanceAttenuationMode = DistanceAttenuationMode.INVERSE_SQUARED,
                reverbVolume = SoundTuning.POINT_REVERB_VOLUME,
            )
        }
        return PicoEntityHandle(entity, isPoint = true)
    }

    override fun createEventEntity(name: String): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            components[ChannelAudioComponent::class.java] = ChannelAudioComponent(volume = 1f)
        }
        return PicoEntityHandle(entity, isPoint = false)
    }

    override fun attachToStage(entity: SoundEntityHandle) {
        val ent = (entity as? PicoEntityHandle)?.entity ?: return
        addStage?.invoke(ent)
    }

    override fun attachToWorld(entity: SoundEntityHandle) {
        val ent = (entity as? PicoEntityHandle)?.entity ?: return
        addWorld?.invoke(ent)
    }

    override fun logInfo(message: String) {
        Log.i(TAG, message)
    }

    override fun logWarn(message: String) {
        Log.w(TAG, message)
    }
}

private class PicoAssetHandle(override val label: String, val asset: AudioAsset) : SoundAssetHandle {
    override fun close() {
        asset.close()
    }
}

private class PicoControllerHandle(private val ctrl: AudioPlayerController) : SoundControllerHandle {
    override val isPlaying: Boolean get() = ctrl.isPlaying()
    override val volume: Float get() = ctrl.getVolume()
    override fun setLoop(loop: Boolean) { ctrl.setLoop(loop) }
    override fun setVolume(volume: Float) { ctrl.setVolume(volume.coerceIn(0f, 1f)) }
    override fun setPlaybackSpeed(speed: Float) {
        runCatching { ctrl.setPlaybackSpeed(speed.coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)) }
    }
    override fun fade(targetVolume: Float, durationMs: Long) {
        ctrl.fade(targetVolume.coerceIn(0f, 1f), durationMs, AudioInterpolatorType.CUBIC)
    }
    override fun play() { ctrl.play() }
    override fun pause() { ctrl.pause() }
    override fun resume() { ctrl.resume() }
    override fun stop() { ctrl.stop() }
    override fun close() { ctrl.close() }
}

private class PicoEntityHandle(val entity: Entity, private val isPoint: Boolean) : SoundEntityHandle {
    override fun setPosition(pos: Vec3) {
        PaintedBatchRenderer.setTransform(entity, pos = Vector3(pos.x, pos.y, pos.z))
    }

    override fun setComponentVolume(volume: Float) {
        if (isPoint) {
            entity.components[ObjectAudioComponent::class.java]?.volume = volume.coerceIn(0f, 1f)
        }
    }

    override fun prepare(asset: SoundAssetHandle): SoundControllerHandle? {
        val audioAsset = (asset as? PicoAssetHandle)?.asset ?: return null
        return try {
            PicoControllerHandle(entity.prepareAudio(audioAsset))
        } catch (t: Throwable) {
            Log.w(TAG, "sound_prepare_error label=${asset.label} reason=${t.message ?: t.javaClass.simpleName}")
            null
        }
    }

    override fun destroy() {
        runCatching { entity.destroy(true) }
    }
}
