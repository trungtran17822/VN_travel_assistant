package com.smartheritage.feature.timelensar

import android.graphics.Bitmap
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import android.view.SurfaceView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.MaterialProvider
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.smartheritage.core.inputsource.SensorPose
import com.smartheritage.core.thermal.ModelLod
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight 3D Filament Engine Controller prioritizing Vulkan for Qualcomm Adreno GPUs.
 *
 * Capabilities:
 *  - Creates Filament [Engine] with [Engine.Backend.VULKAN] first (fallback to OPENGL if unavailable).
 *  - Loads Draco-capable `.glb` files via Filament `gltfio` ([AssetLoader] + [ResourceLoader]).
 *  - Dynamically hot-swaps LOD files (`_high.glb`, `_med.glb`, `_low.glb`) when ThermalTier changes.
 *  - Anchors 3D heritage models to IMU fused [SensorPose] (or touch orbit in QDC / SnapshotARMode).
 *  - Strictly releases all GPU/VRAM entities, buffers, and assets on IDLE or monument change.
 */
class FilamentArEngineController(
    private val onVramReleased: () -> Unit = {},
) {
    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var cameraEntity: Int = 0
    private var sunLightEntity: Int = 0
    private var swapChain: SwapChain? = null
    private var uiHelper: UiHelper? = null
    private var displayHelper: DisplayHelper? = null

    private var materialProvider: MaterialProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var activeAsset: FilamentAsset? = null

    private var loadedModelPath: String? = null
    private val initialized = AtomicBoolean(false)

    var activeBackendLabel: String = "Adreno Vulkan"
        private set

    private val modelMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    fun attachToSurfaceView(surfaceView: SurfaceView) {
        if (initialized.getAndSet(true)) return

        try {
            Filament.init()
            Gltfio.init()

            val createdEngine = try {
                activeBackendLabel = "Adreno Vulkan (Filament)"
                Engine.create(Engine.Backend.VULKAN)
            } catch (vkErr: Throwable) {
                Log.w(TAG, "Vulkan unavailable on this device, falling back to OpenGL ES: ${vkErr.message}")
                activeBackendLabel = "Adreno OpenGL ES (Filament)"
                Engine.create(Engine.Backend.OPENGL)
            }

            engine = createdEngine
            renderer = createdEngine.createRenderer().apply {
                // Transparent clear so live CameraX / QDC stream remains visible behind 3D monument
                clearOptions = Renderer.ClearOptions().apply {
                    clear = true
                    clearColor = floatArrayOf(0f, 0f, 0f, 0f)
                }
            }
            scene = createdEngine.createScene()
            view = createdEngine.createView().apply {
                this.scene = this@FilamentArEngineController.scene
                blendMode = View.BlendMode.TRANSLUCENT
                isPostProcessingEnabled = true
            }

            cameraEntity = EntityManager.get().create()
            camera = createdEngine.createCamera(cameraEntity).apply {
                lookAt(
                    0.0, 2.8, 12.5,
                    0.0, 2.4, 0.0,
                    0.0, 1.0, 0.0,
                )
            }
            view?.camera = camera

            // Directional heritage sunlight
            sunLightEntity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(1.0f, 0.96f, 0.88f)
                .intensity(95_000.0f)
                .direction(-0.4f, -1.0f, -0.5f)
                .castShadows(false)
                .build(createdEngine, sunLightEntity)
            scene?.addEntity(sunLightEntity)

            materialProvider = UbershaderProvider(createdEngine)
            assetLoader = AssetLoader(createdEngine, materialProvider!!, EntityManager.get())
            resourceLoader = ResourceLoader(createdEngine, /* normalizeSkinningWeights = */ true)

            displayHelper = DisplayHelper(surfaceView.context)
            uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
                isOpaque = false
                renderCallback = object : UiHelper.RendererCallback {
                    override fun onNativeWindowChanged(surface: Surface) {
                        swapChain?.let { createdEngine.destroySwapChain(it) }
                        swapChain = createdEngine.createSwapChain(surface)
                        displayHelper?.attach(renderer!!, surfaceView.display)
                    }

                    override fun onDetachedFromSurface() {
                        displayHelper?.detach()
                        swapChain?.let {
                            createdEngine.destroySwapChain(it)
                            createdEngine.flushAndWait()
                        }
                        swapChain = null
                    }

                    override fun onResized(width: Int, height: Int) {
                        view?.viewport = Viewport(0, 0, width, height)
                        val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
                        camera?.setProjection(45.0, aspect, 0.1, 120.0, Camera.Fov.VERTICAL)
                    }
                }
                attachTo(surfaceView)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Filament init skipped (headless/emulator without GPU): ${t.message}")
            initialized.set(false)
        }
    }

    /**
     * Loads a local `.glb` file matching the active monument and [ModelLod].
     * Unloads any previously active model first to guarantee zero VRAM leaks.
     */
    fun loadGlbModel(glbFile: File?, lod: ModelLod) {
        val path = glbFile?.absolutePath
        if (path == null) {
            unloadActiveModel()
            return
        }
        if (path == loadedModelPath && activeAsset != null) return

        unloadActiveModel()

        val loader = assetLoader ?: return
        val resLoader = resourceLoader ?: return
        val currentScene = scene ?: return

        try {
            val bytes = glbFile.readBytes()
            val buffer = ByteBuffer.allocateDirect(bytes.size).apply {
                put(bytes)
                rewind()
            }
            val asset = loader.createAsset(buffer) ?: return
            resLoader.loadResources(asset)
            asset.releaseSourceData()
            currentScene.addEntities(asset.entities)
            activeAsset = asset
            loadedModelPath = path
            Log.i(TAG, "Loaded Filament GLB (${lod.label}): ${glbFile.name} (${bytes.size} bytes)")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to load GLB ${glbFile.name}: ${t.message}")
        }
    }

    /**
     * Updates 3D heritage model world transform from fused IMU [SensorPose] + era scale,
     * and submits a single Vulkan/GL frame if swapChain is ready.
     */
    fun renderFrame(
        frameTimeNanos: Long,
        pose: SensorPose,
        eraScale: Float,
        distanceHintMeters: Float,
    ) {
        val currentEngine = engine ?: return
        val currentRenderer = renderer ?: return
        val currentSwapChain = swapChain ?: return
        val currentView = view ?: return

        activeAsset?.let { asset ->
            val tm = currentEngine.transformManager
            val rootInstance = tm.getInstance(asset.root)
            if (rootInstance != 0) {
                Matrix.setIdentityM(modelMatrix, 0)
                val zDepth = -(distanceHintMeters.coerceIn(8f, 30f) * 0.28f)
                Matrix.translateM(modelMatrix, 0, 0f, -1.2f, zDepth)
                Matrix.rotateM(modelMatrix, 0, pose.yawDeg, 0f, 1f, 0f)
                Matrix.rotateM(modelMatrix, 0, pose.pitchDeg.coerceIn(-35f, 35f), 1f, 0f, 0f)
                val s = (eraScale * 0.52f).coerceIn(0.25f, 1.25f)
                Matrix.scaleM(modelMatrix, 0, s, s, s)
                tm.setTransform(rootInstance, modelMatrix)
            }
        }

        if (currentRenderer.beginFrame(currentSwapChain, frameTimeNanos)) {
            currentRenderer.render(currentView)
            currentRenderer.endFrame()
        }
    }

    /**
     * Frees active `.glb` FilamentAsset and flushes GPU VRAM immediately
     * (invoked on monument switch or returning to IDLE).
     */
    fun unloadActiveModel() {
        val currentEngine = engine
        val currentScene = scene
        val asset = activeAsset
        if (asset != null && currentEngine != null && currentScene != null) {
            currentScene.removeEntities(asset.entities)
            assetLoader?.destroyAsset(asset)
            currentEngine.flushAndWait()
            onVramReleased()
            Log.i(TAG, "Released Filament model VRAM: $loadedModelPath")
        }
        activeAsset = null
        loadedModelPath = null
    }

    /**
     * Full teardown of Filament GPU resources, swapchain, and Vulkan/GL engine.
     */
    fun releaseGpuResources() {
        unloadActiveModel()
        val currentEngine = engine ?: return
        try {
            uiHelper?.detach()
            displayHelper?.detach()
            swapChain?.let { currentEngine.destroySwapChain(it) }
            resourceLoader?.destroy()
            assetLoader?.destroy()
            materialProvider?.destroyMaterials()
            materialProvider?.destroy()
            scene?.let {
                if (sunLightEntity != 0) it.removeEntity(sunLightEntity)
                currentEngine.destroyScene(it)
            }
            if (sunLightEntity != 0) {
                currentEngine.destroyEntity(sunLightEntity)
                EntityManager.get().destroy(sunLightEntity)
            }
            if (cameraEntity != 0) {
                currentEngine.destroyCameraComponent(cameraEntity)
                EntityManager.get().destroy(cameraEntity)
            }
            view?.let { currentEngine.destroyView(it) }
            renderer?.let { currentEngine.destroyRenderer(it) }
            currentEngine.flushAndWait()
            currentEngine.destroy()
            onVramReleased()
        } catch (t: Throwable) {
            Log.w(TAG, "Error during Filament releaseGpuResources: ${t.message}")
        } finally {
            engine = null
            renderer = null
            scene = null
            view = null
            camera = null
            swapChain = null
            uiHelper = null
            displayHelper = null
            assetLoader = null
            resourceLoader = null
            materialProvider = null
            initialized.set(false)
        }
    }

    companion object {
        private const val TAG = "FilamentArEngine"
    }
}

/**
 * Holds frozen background camera frame when HOT thermal tier activates [SnapshotARMode].
 */
data class SnapshotArState(
    val isActive: Boolean = false,
    val frozenBackdrop: Bitmap? = null,
    val manualYawDeg: Float = 15f,
    val manualPitchDeg: Float = -8f,
)
