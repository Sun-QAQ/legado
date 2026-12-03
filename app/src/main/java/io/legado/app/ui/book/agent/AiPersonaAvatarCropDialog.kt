package io.legado.app.ui.book.agent

import android.app.Dialog
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.databinding.DialogAiPersonaAvatarCropBinding
import io.legado.app.lib.theme.ThemePalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.File
import kotlin.math.roundToInt

class AiPersonaAvatarCropDialog : DialogFragment() {
    private var binding: DialogAiPersonaAvatarCropBinding? = null
    private var loadJob: Job? = null
    private var previewGif: File? = null
    private val uri get() = Uri.parse(requireNotNull(requireArguments().getString(URI_KEY)))

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val views = DialogAiPersonaAvatarCropBinding.inflate(layoutInflater)
        binding = views
        val cropView = views.avatarCropImage
        cropView.onZoomChanged = { zoom -> views.avatarZoom.progress = ((zoom - 1f) * 100).roundToInt() }
        cropView.setCrop(PersonaAvatarCrop.fromArray(savedInstanceState?.getFloatArray(CROP_KEY)) ?: PersonaAvatarCrop())
        views.avatarZoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) cropView.setZoom(1f + progress / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.ai_persona_adjust_avatar)
            .setView(views.root)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.reset, null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                parentFragmentManager.setFragmentResult(
                    REQUEST_KEY, bundleOf(URI_KEY to uri.toString(), CROP_KEY to cropView.crop.toArray())
                )
            }
            .create()
    }

    override fun onStart() {
        super.onStart()
        val views = binding ?: return
        val alert = dialog as AlertDialog
        val palette = ThemePalette(requireContext())
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(palette.text)
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(palette.secondaryText)
        alert.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(palette.secondaryText)
        alert.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            views.avatarCropImage.setCrop(PersonaAvatarCrop())
        }
        updateControls(views, views.avatarCropImage.drawable != null)
        if (loadJob == null) loadImage(views)
    }

    private fun loadImage(views: DialogAiPersonaAvatarCropBinding) {
        val appContext = requireContext().applicationContext
        val source = uri
        loadJob = lifecycleScope.launch {
            var temporary: File? = null
            try {
                val model: Any = runInterruptible(Dispatchers.IO) {
                    copyPersonaAvatarGif(appContext, source) {
                        File.createTempFile("persona-avatar-preview-", ".gif", appContext.cacheDir)
                            .also { temporary = it }
                    } ?: source
                }
                previewGif = temporary
                Glide.with(this@AiPersonaAvatarCropDialog).load(model)
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .skipMemoryCache(true)
                    .downsample(DownsampleStrategy.FIT_CENTER)
                    .dontTransform()
                    .override(PERSONA_AVATAR_PREVIEW_SIZE)
                    .listener(object : RequestListener<Drawable> {
                        override fun onLoadFailed(
                            e: GlideException?, model: Any, target: Target<Drawable>, isFirstResource: Boolean
                        ): Boolean {
                            views.avatarCropMessage.setText(R.string.ai_persona_avatar_read_error)
                            return false
                        }

                        override fun onResourceReady(
                            resource: Drawable, model: Any, target: Target<Drawable>,
                            dataSource: DataSource, isFirstResource: Boolean
                        ): Boolean {
                            updateControls(views, true)
                            return false
                        }
                    }).into(views.avatarCropImage)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                views.avatarCropMessage.setText(R.string.ai_persona_avatar_read_error)
            } finally {
                if (temporary != previewGif) temporary?.delete()
            }
        }
    }

    private fun updateControls(views: DialogAiPersonaAvatarCropBinding, ready: Boolean) {
        val alert = dialog as? AlertDialog ?: return
        views.avatarCropMessage.isVisible = !ready
        views.avatarZoom.isEnabled = ready
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL).forEach { button ->
            alert.getButton(button)?.apply {
                isEnabled = ready
                alpha = if (ready) 1f else 0.5f
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding?.avatarCropImage?.let { outState.putFloatArray(CROP_KEY, it.crop.toArray()) }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        binding?.avatarCropImage?.let { Glide.with(requireContext().applicationContext).clear(it) }
        previewGif?.delete()
        previewGif = null
        binding = null
        super.onDestroyView()
    }

    companion object {
        internal const val REQUEST_KEY = "personaAvatarCrop"
        internal const val URI_KEY = "imageUri"
        internal const val CROP_KEY = "imageCrop"

        internal fun newInstance(uri: Uri) = AiPersonaAvatarCropDialog().apply {
            arguments = bundleOf(URI_KEY to uri.toString())
        }
    }
}
