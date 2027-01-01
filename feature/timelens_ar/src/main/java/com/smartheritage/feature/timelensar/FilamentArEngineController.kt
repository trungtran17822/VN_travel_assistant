package com.smartheritage.feature.timelensar

import android.graphics.Bitmap
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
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
import com.smartheritage.core.thermal.ModelLod
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Grounded, Fixed-Pivot Orbit Filament 3D Engine Controller (Vulkan priority for Adreno GPUs).
 *
 * Key Task 3 Architectural Upgrades:
 *  1. **True Center-Pivot Grounding**: Reads the loaded GLB's exact AABB (`asset.boundingBox`),
 *     shifts the model root by `(-centerX, -minY, -centerZ)` and normalizes its scale so the
 *     horizontal base center sits strictly at `(0, 0, 0)` resting flush on `y = 0`.
 *  2. **True Orbit Camera**: Orbits the camera `(yaw, pitch, distance)` strictly around fixed
 *     world focus `(0, focusTargetY, 0)` with pitch clamped to 12..68 deg — eliminating all
 *     off-center drift and underside flips.
 *  3. **3-Point Heritage Lighting + Spherical-Harmonics Ambient IBL**: Warm sunlight key light +
 *     cool sky rim fill + ambient spherical harmonics indirect light so roofs, timber pillars,
 *     limestone steps, and courtyard bases look sculpted and rich (zero pitch-black flat backfaces).
 *  4. **Transparent TextureView Layering**: Cleanly composites over `HeritageEnvironmentBackdrop`
 *     sky/horizon gradients without ever clearing to opaque black.
 */
class FilamentArEngineController(
    private val onVramReleased: () -> Unit = {},
    private val onModelLoadedChanged: (Boolean) -> Unit = {},
) {
    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var cameraEntity: Int = 0
    private var keyLightEntity: Int = 0
    private var fillLightEntity: Int = 0
    private var indirectLight: IndirectLight? = null
    private var swapChain: SwapChain? = null
    private var uiHelper: UiHelper? = null
    private var displayHelper: DisplayHelper? = null

    private var materialProvider: MaterialProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var activeAsset: FilamentAsset? = null

    private var loadedModelPath: String? = null
    private var pendingGlbFile: File? = null
    private var pendingLod: ModelLod = ModelLod.HIGH
    private val initialized = AtomicBoolean(false)

    val isModelLoaded: Boolean
        get() = activeAsset != null && swapChain != null

    private var pivotTransform = GroundedPivotTransform(
        offsetX = 0f,
        offsetY = 0f,
        offsetZ = 0f,
        uniformScale = 0.65f,
        normalizedHeight = 5.2f,
        focusTargetY = 2.1f,
    )

    var activeBackendLabel: String = "Adreno Vulkan"
        private set

    private val modelMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    fun attachToTextureView(textureView: TextureView) {
        textureView.isOpaque = false
        attachInternal(
            context = textureView.context,
            getDisplay = { textureView.display },
            attachHelper = { helper -> helper.attachTo(textureView) },
        )
    }

    fun attachToSurfaceView(surfaceView: SurfaceView) {
        attachInternal(
            context = surfaceView.context,
            getDisplay = { surfaceView.display },
            attachHelper = { helper -> helper.attachTo(surfaceView) },
        )
    }

    private fun attachInternal(
        context: android.content.Context,
        getDisplay: () -> android.view.Display?,
        attachHelper: (UiHelper) -> Unit,
    ) {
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
            camera = createdEngine.createCamera(cameraEntity)
            view?.camera = camera

            // 1) Warm golden-hour directional sunlight (Key Light)
            keyLightEntity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(1.0f, 0.94f, 0.84f)
                .intensity(110_000.0f)
                .direction(-0.48f, -0.82f, -0.32f)
                .castShadows(false)
                .build(createdEngine, keyLightEntity)
            scene?.addEntity(keyLightEntity)

            // 2) Soft cool sky fill light from opposite azimuth (prevents dark flat backfaces)
            fillLightEntity = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(0.76f, 0.86f, 1.0f)
                .intensity(42_000.0f)
                .direction(0.55f, -0.35f, 0.72f)
                .castShadows(false)
                .build(createdEngine, fillLightEntity)
            scene?.addEntity(fillLightEntity)

            // 3) Warm-sky / earth-bounce 1-band Spherical Harmonics ambient IndirectLight
            val shIrradiance = floatArrayOf(
                0.78f, 0.75f, 0.70f, // L00 ambient base
                0.18f, 0.22f, 0.26f, // L1-1 sky tint
                0.14f, 0.13f, 0.11f, // L10 top-bottom gradient
                0.08f, 0.06f, 0.04f, // L11 subtle warm side bounce
            )
            indirectLight = IndirectLight.Builder()
                .irradiance(2, shIrradiance)
                .intensity(28_000.0f)
                .build(createdEngine)
            scene?.indirectLight = indirectLight

            materialProvider = UbershaderProvider(createdEngine)
            assetLoader = AssetLoader(createdEngine, materialProvider!!, EntityManager.get())
            resourceLoader = ResourceLoader(createdEngine, true)

            displayHelper = DisplayHelper(context)
            uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
                isOpaque = false
                renderCallback = object : UiHelper.RendererCallback {
                    override fun onNativeWindowChanged(surface: Surface) {
                        swapChain?.let { createdEngine.destroySwapChain(it) }
                        swapChain = createdEngine.createSwapChain(surface)
                        getDisplay()?.let { display ->
                            displayHelper?.attach(renderer!!, display)
                        }
                        pendingGlbFile?.let { file ->
                            if (activeAsset == null) {
                                loadGlbModel(file, pendingLod)
                            }
                        }
                        onModelLoadedChanged(activeAsset != null && swapChain != null)
                    }

                    override fun onDetachedFromSurface() {
                        displayHelper?.detach()
                        swapChain?.let {
                            createdEngine.destroySwapChain(it)
                            createdEngine.flushAndWait()
                        }
                        swapChain = null
                        onModelLoadedChanged(false)
                    }

                    override fun onResized(width: Int, height: Int) {
                        view?.viewport = Viewport(0, 0, width, height)
                        val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
                        val fovDirection = if (aspect < 1.0) {
                            Camera.Fov.HORIZONTAL
                        } else {
                            Camera.Fov.VERTICAL
                        }
                        camera?.setProjection(40.0, aspect, 0.1, 140.0, fovDirection)
                    }
                }
                attachHelper(this)
            }

            // Flush any GLB load requested before AndroidView attached Filament (fixes Compose LaunchedEffect race!)
            pendingGlbFile?.let { queuedFile ->
                loadGlbModel(queuedFile, pendingLod)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Filament init skipped (headless/emulator without GPU): ${t.message}")
            initialized.set(false)
            onModelLoadedChanged(false)
        }
    }

    /**
     * Loads a local `.glb` file, computes its exact AABB, and locks its horizontal base
     * center flush onto world origin `(0, 0, 0)`.
     * Safe to invoke before `attachToTextureView` completes — queues automatically.
     */
    fun loadGlbModel(glbFile: File?, lod: ModelLod) {
        pendingGlbFile = glbFile
        pendingLod = lod

        val path = glbFile?.absolutePath
        if (path == null) {
            unloadActiveModel()
            return
        }
        if (path == loadedModelPath && activeAsset != null) {
            onModelLoadedChanged(swapChain != null)
            return
        }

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
            val asset = loader.createAsset(buffer) ?: run {
                onModelLoadedChanged(false)
                return
            }
            resLoader.loadResources(asset)
            asset.releaseSourceData()
            currentScene.addEntities(asset.entities)

            // Exact AABB normalization -> horizontal center at (0, 0), base flush at y = 0
            val box = asset.boundingBox
            val c = box.center
            val he = box.halfExtent
            val aabb = AabbBounds(
                minX = c[0] - he[0],
                maxX = c[0] + he[0],
                minY = c[1] - he[1],
                maxY = c[1] + he[1],
                minZ = c[2] - he[2],
                maxZ = c[2] + he[2],
            )
            pivotTransform = OrbitCameraMath.computeGroundedPivotTransform(aabb, targetMaxSpan = 10.4f)

            activeAsset = asset
            loadedModelPath = path
            onModelLoadedChanged(swapChain != null)
            Log.i(
                TAG,
                "Loaded grounded Filament GLB (${lod.label}): ${glbFile.name} | AABB=${aabb.sizeX}x${aabb.sizeY}x${aabb.sizeZ} scale=${pivotTransform.uniformScale}",
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to load GLB ${glbFile.name}: ${t.message}")
            onModelLoadedChanged(false)
        }
    }

    /**
     * Renders a single frame with:
     *  - Model planted statically at world origin `(0, 0, 0)` (scaled gently by `eraScale`)
     *  - Camera orbiting strictly around fixed focus `(0, focusTargetY, 0)` using [OrbitCameraState]
     */
    fun renderFrame(
        frameTimeNanos: Long,
        orbitCamera: OrbitCameraState,
        eraScale: Float,
    ) {
        val currentEngine = engine ?: return
        val currentRenderer = renderer ?: return
        val currentSwapChain = swapChain ?: return
        val currentView = view ?: return
        val currentCamera = camera ?: return

        val clampedEraScale = eraScale.coerceIn(0.82f, 1.08f)

        activeAsset?.let { asset ->
            val tm = currentEngine.transformManager
            val rootInstance = tm.getInstance(asset.root)
            if (rootInstance != 0) {
                val s = pivotTransform.uniformScale * clampedEraScale
                Matrix.setIdentityM(modelMatrix, 0)
                // Slight upward lift in world space so the monument sits comfortably in the upper-center
                // visual focus zone above the bottom floating story & timeline cards
                Matrix.translateM(modelMatrix, 0, 0f, 1.15f, 0f)
                Matrix.scaleM(modelMatrix, 0, s, s, s)
                Matrix.translateM(
                    modelMatrix,
                    0,
                    pivotTransform.offsetX,
                    pivotTransform.offsetY,
                    pivotTransform.offsetZ,
                )
                tm.setTransform(rootInstance, modelMatrix)
            }
        }

        val focusY = (1.15f + pivotTransform.focusTargetY * clampedEraScale) - 0.65f
        val eye = OrbitCameraMath.computeOrbitEyePosition(
            focusTargetY = focusY,
            yawDeg = orbitCamera.yawDeg,
            pitchDeg = orbitCamera.pitchDeg,
            distance = orbitCamera.distance,
        )
        currentCamera.lookAt(
            eye.x,
            eye.y,
            eye.z,
            0.0,
            focusY.toDouble(),
            0.0,
            0.0,
            1.0,
            0.0,
        )

        if (currentRenderer.beginFrame(currentSwapChain, frameTimeNanos)) {
            currentRenderer.render(currentView)
            currentRenderer.endFrame()
        }
    }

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
                if (keyLightEntity != 0) it.removeEntity(keyLightEntity)
                if (fillLightEntity != 0) it.removeEntity(fillLightEntity)
                it.indirectLight = null
                currentEngine.destroyScene(it)
            }
            indirectLight?.let { currentEngine.destroyIndirectLight(it) }
            if (keyLightEntity != 0) {
                currentEngine.destroyEntity(keyLightEntity)
                EntityManager.get().destroy(keyLightEntity)
            }
            if (fillLightEntity != 0) {
                currentEngine.destroyEntity(fillLightEntity)
                EntityManager.get().destroy(fillLightEntity)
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
            indirectLight = null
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

data class SnapshotArState(
    val isActive: Boolean = false,
    val frozenBackdrop: Bitmap? = null,
    val manualYawDeg: Float = OrbitCameraState.DEFAULT_YAW_DEG,
    val manualPitchDeg: Float = OrbitCameraState.DEFAULT_PITCH_DEG,
)
