package io.legado.app.ui.book.agent

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.bumptech.glide.load.resource.gif.GifDrawable
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPersona
import io.legado.app.help.storage.BackupAES
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class AiPersonaAvatarTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun savesPickedPhotoAndEditsThePersonaFromItsChatHeader() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val showAi = prefs.getBoolean(PreferKey.showAi, true)
        val name = "星云 · 头像测试"
        val persona = AiPersona(name = name, prompt = "合成测试人格")
        val photo = File.createTempFile("persona-avatar-", ".png", context.cacheDir)
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            createPhoto(photo)
            appDb.aiPersonaDao.insert(persona)
            ActivityScenario.launch(AiPersonaManageActivity::class.java).use { scenario ->
                val editor = openEditor(scenario, persona)
                val cropDialog = pickPhoto(editor, photo)
                lateinit var selection: PersonaAvatarCrop
                instrumentation.runOnMainSync {
                    val view = cropDialog.requireDialog().findViewById<PersonaAvatarCropView>(R.id.avatar_crop_image)
                    val slider = cropDialog.requireDialog().findViewById<SeekBar>(R.id.avatar_zoom)
                    repeat(6) {
                        slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                    }
                    dragLeft(view)
                    selection = view.crop
                    assertTrue(selection.zoom > 1f)
                    assertTrue(selection.centerX > 0.5f)
                    context.cacheDir.resolve("ai_persona_avatar_crop.png").outputStream().use {
                        cropDialog.requireDialog().window!!.decorView.drawToBitmap()
                            .compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    confirmCrop(cropDialog)
                }
                await("avatar preview") {
                    editor.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview).hasPhoto()
                }
                assertNull(appDb.aiPersonaDao.get(persona.id)?.avatar)
                instrumentation.runOnMainSync {
                    context.cacheDir.resolve("ai_persona_avatar_editor.png").outputStream().use {
                        editor.requireView().drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    save(editor)
                }
                await("avatar saved") { !editor.isAdded }
                val saved = requireNotNull(appDb.aiPersonaDao.get(persona.id)?.avatar)
                val bytes = Base64.decode(saved, Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                assertEquals(PERSONA_AVATAR_SIZE, bounds.outWidth)
                assertEquals(PERSONA_AVATAR_SIZE, bounds.outHeight)
                val original = BitmapFactory.decodeFile(photo.path)
                val cropped = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val square = selection.square(original.width, original.height)
                val expected = original.getPixel(
                    (square.left + square.side / 2).toInt(), (square.top + square.side / 2).toInt()
                )
                assertColor(expected, cropped.getPixel(cropped.width / 2, cropped.height / 2))
                original.recycle()
                cropped.recycle()

                val cancelled = openEditor(scenario, persona)
                await("saved preview") {
                    cancelled.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview).hasPhoto()
                }
                val abandonedCrop = pickPhoto(cancelled, photo)
                instrumentation.runOnMainSync {
                    val alert = abandonedCrop.requireDialog() as AlertDialog
                    alert.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
                }
                await("crop cancelled") { !abandonedCrop.isAdded }
                assertTrue(photo.delete())
                instrumentation.runOnMainSync {
                    assertTrue(cancelled.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview).hasPhoto())
                    cancelled.requireView().findViewById<View>(R.id.remove_avatar).performClick()
                    cancelled.dismiss()
                }
                await("editor dismissed") { !cancelled.isAdded }
                assertEquals(saved, appDb.aiPersonaDao.get(persona.id)?.avatar)
            }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity {
                    activity = it
                    it.findViewById<BottomNavigationView>(R.id.bottom_navigation_view).selectedItemId = R.id.menu_ai
                }
                await("contacts search") { activity.findViewById<EditText>(R.id.contact_search) != null }
                instrumentation.runOnMainSync {
                    activity.findViewById<EditText>(R.id.contact_search).setText(name)
                }
                lateinit var row: View
                await("contact avatar") {
                    val contacts = activity.findViewById<RecyclerView>(R.id.contacts)
                    val result = contacts.children.singleOrNull()
                    if (contacts.adapter?.itemCount == 1 &&
                        result?.findViewById<AgentContactAvatar>(R.id.avatar).hasPhoto()
                    ) {
                        row = requireNotNull(result)
                        true
                    } else false
                }
                instrumentation.runOnMainSync { assertTrue(row.performClick()) }
                await("chat avatars") {
                    activity.window.decorView.hasWindowFocus() &&
                        !activity.findViewById<View>(R.id.view_pager_main).isShown &&
                        activity.findViewById<AgentContactAvatar>(R.id.agent_title_avatar).hasPhoto() &&
                        activity.findViewById<View>(R.id.agent_empty).isShown &&
                        activity.findViewById<View>(R.id.agent_persona_header).isClickable
                }
                lateinit var chat: AgentChatFragment
                scenario.onActivity {
                    chat = it.supportFragmentManager.findFragmentByTag(AgentContactKey(persona.id).tag) as AgentChatFragment
                    val chatView = chat.requireView()
                    assertCenteredChatHeader(chatView)
                    val header = chatView.findViewById<View>(R.id.agent_chat_header).drawToBitmap()
                    try {
                        File(context.getExternalFilesDir(null), "agent_chat_header.png").outputStream().use { file ->
                            header.compress(Bitmap.CompressFormat.PNG, 100, file)
                        }
                    } finally {
                        header.recycle()
                    }
                }
                val newName = "星河 · 头像测试"
                val newPrompt = "你是更新后的合成测试人格。"
                tapChatHeader(activity, R.id.agent_title_avatar)
                val avatarEditor = awaitEditor(chat.childFragmentManager)
                instrumentation.runOnMainSync {
                    val view = avatarEditor.requireView()
                    assertEquals(name, view.findViewById<EditText>(R.id.tv_name).text.toString())
                    view.findViewById<EditText>(R.id.tv_name).setText(newName)
                    view.findViewById<EditText>(R.id.tv_prompt).setText(newPrompt)
                    save(avatarEditor)
                }
                await("updated name in chat") {
                    !avatarEditor.isAdded && activity.window.decorView.hasWindowFocus() &&
                        activity.findViewById<TextView>(R.id.tv_agent_persona).text.toString() == newName
                }

                tapChatHeader(activity, R.id.tv_agent_persona)
                val nameEditor = awaitEditor(chat.childFragmentManager)
                instrumentation.runOnMainSync {
                    val view = nameEditor.requireView()
                    assertEquals(newName, view.findViewById<EditText>(R.id.tv_name).text.toString())
                    assertEquals(newPrompt, view.findViewById<EditText>(R.id.tv_prompt).text.toString())
                    assertTrue(view.findViewById<View>(R.id.remove_avatar).performClick())
                    save(nameEditor)
                }
                await("updated avatar in chat") {
                    !nameEditor.isAdded &&
                        activity.findViewById<AgentContactAvatar>(R.id.agent_title_avatar).text.toString() == "星"
                }
                val updated = requireNotNull(appDb.aiPersonaDao.get(persona.id))
                assertEquals(newName, updated.name)
                assertEquals(newPrompt, updated.prompt)
                assertNull(updated.avatar)
            }
        } finally {
            photo.delete()
            appDb.aiPersonaDao.delete(persona.id)
            prefs.edit().putBoolean(PreferKey.showAi, showAi).apply()
        }
    }

    @Test
    fun savesLargeCroppedGifAndPlaysItsFramesInTheChatTitle() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val showAi = prefs.getBoolean(PreferKey.showAi, true)
        val persona = AiPersona(name = "头像动图测试", prompt = "合成人格")
        val exampleGif = addLargeGifComment(Base64.decode(GIF_FIXTURE, Base64.DEFAULT))
        val file = File.createTempFile("persona-avatar-", ".gif", context.cacheDir)
        val selection = PersonaAvatarCrop(0.75f, 0.5f, 2f)
        var saved: String? = null
        try {
            file.writeBytes(exampleGif)
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            appDb.aiPersonaDao.insert(persona)
            ActivityScenario.launch(AiPersonaManageActivity::class.java).use { scenario ->
                val editor = openEditor(scenario, persona)
                val cropDialog = pickPhoto(editor, file)
                await("animated crop preview") {
                    val view = cropDialog.requireDialog().findViewById<PersonaAvatarCropView>(R.id.avatar_crop_image)
                    (view.drawable as? GifDrawable)?.isRunning == true
                }
                instrumentation.runOnMainSync {
                    val view = cropDialog.requireDialog().findViewById<PersonaAvatarCropView>(R.id.avatar_crop_image)
                    view.setCrop(selection)
                    confirmCrop(cropDialog)
                }
                await("animated avatar preview") {
                    val avatar = editor.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview)
                    (avatar.background as? GifDrawable)?.isRunning == true
                }
                instrumentation.runOnMainSync { save(editor) }
                await("GIF saved") { !editor.isAdded }
            }
            saved = requireNotNull(appDb.aiPersonaDao.get(persona.id)?.avatar)
            val gif = requireNotNull(AnimatedPersonaAvatar.parse(saved))
            assertEquals(selection, gif.crop)
            assertEquals(GifAvatarStorage.FILE, gif.storage)
            val storedFile = requireNotNull(PersonaAvatarFiles.file(context, gif))
            assertArrayEquals(exampleGif, storedFile.readBytes())
            assertAvatarBackupRoundTrip(saved, storedFile)
            assertTrue(file.delete())

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.openAgentChat(AgentContact(AgentContactKey(persona.id), persona.name)) }
                lateinit var view: AgentContactAvatar
                scenario.onActivity { view = it.findViewById(R.id.agent_title_avatar) }
                await("animated chat avatar") { (view.background as? GifDrawable)?.isRunning == true }
                lateinit var drawable: GifDrawable
                var firstFrame = -1
                instrumentation.runOnMainSync {
                    drawable = view.background as GifDrawable
                    assertEquals(2, drawable.frameCount)
                    assertEquals(PERSONA_AVATAR_SIZE, drawable.intrinsicWidth)
                    assertEquals(PERSONA_AVATAR_SIZE, drawable.intrinsicHeight)
                    firstFrame = drawable.frameIndex
                    val frame = view.drawToBitmap()
                    val color = if (firstFrame == 1) Color.rgb(59, 134, 232) else Color.rgb(32, 196, 88)
                    assertColor(color, frame.getPixel(frame.width / 2, frame.height / 2))
                    assertEquals(0, Color.alpha(frame.getPixel(0, 0)))
                    frame.recycle()
                }
                await("next GIF frame") { drawable.frameIndex != firstFrame }
            }
        } finally {
            file.delete()
            appDb.aiPersonaDao.delete(persona.id)
            PersonaAvatarFiles.delete(context, saved, GifAvatarStorage.FILE)
            prefs.edit().putBoolean(PreferKey.showAi, showAi).apply()
        }
    }

    @Test
    fun previewsGifWithASideLargerThan1024Pixels() {
        val context = instrumentation.targetContext
        val persona = AiPersona(name = "大尺寸 GIF 测试", prompt = "合成人格")
        val file = File.createTempFile("persona-avatar-wide-", ".gif", context.cacheDir)
        try {
            val gif = Base64.decode(GIF_FIXTURE, Base64.DEFAULT).apply {
                // 将 GIF 逻辑画布宽度设为 1100，保留两帧原有的图像区域。
                this[6] = 0x4c
                this[7] = 0x04
            }
            file.writeBytes(gif)
            appDb.aiPersonaDao.insert(persona)
            ActivityScenario.launch(AiPersonaManageActivity::class.java).use { scenario ->
                val cropDialog = pickPhoto(openEditor(scenario, persona), file)
                await("wide GIF preview") {
                    val view = cropDialog.requireDialog().findViewById<PersonaAvatarCropView>(R.id.avatar_crop_image)
                    (view.drawable as? GifDrawable)?.isRunning == true
                }
            }
        } finally {
            file.delete()
            appDb.aiPersonaDao.delete(persona.id)
        }
    }

    private fun addLargeGifComment(gif: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(gif, 0, gif.size - 1)
        write(0x21)
        write(0xfe)
        val block = ByteArray(255) { 'a'.code.toByte() }
        repeat(9000) {
            write(block.size)
            write(block)
        }
        write(0)
        write(0x3b)
    }.toByteArray()

    private fun assertAvatarBackupRoundTrip(avatar: String, source: File) {
        val context = instrumentation.targetContext
        val encrypted = File.createTempFile("persona-avatar-backup-", ".tmp", context.cacheDir)
        val backup = File(encrypted.parentFile, encrypted.nameWithoutExtension).apply { mkdirs() }
        var restored: String? = null
        try {
            val aes = BackupAES()
            source.inputStream().use { input ->
                File(backup, source.name).outputStream().use { output -> aes.encrypt(input, output, false) }
            }
            restored = PersonaAvatarFiles.restore(context, avatar, backup) { cipher, target ->
                cipher.inputStream().use { input ->
                    target.outputStream().use { output -> aes.decrypt(input, output, false) }
                }
            }
            val gif = requireNotNull(AnimatedPersonaAvatar.parse(restored))
            assertEquals(AnimatedPersonaAvatar.parse(avatar)?.crop, gif.crop)
            assertArrayEquals(source.readBytes(), requireNotNull(PersonaAvatarFiles.file(context, gif)).readBytes())
        } finally {
            PersonaAvatarFiles.delete(context, restored, GifAvatarStorage.FILE)
            File(backup, source.name).delete()
            backup.delete()
            encrypted.delete()
        }
    }

    private fun pickPhoto(editor: AiPersonaEditDialog, file: File): AiPersonaAvatarCropDialog {
        val context = instrumentation.targetContext
        val uri = FileProvider.getUriForFile(context, AppConst.authority, file)
        val picker = ActivityResultContracts.PickVisualMedia().createIntent(
            context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
        val filter = IntentFilter(requireNotNull(picker.action)).apply {
            picker.type?.let(::addDataType)
            picker.categories?.forEach(::addCategory)
        }
        val result = Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
        val monitor = instrumentation.addMonitor(filter, result, true)
        try {
            instrumentation.runOnMainSync {
                assertTrue(editor.requireView().findViewById<View>(R.id.choose_avatar).performClick())
            }
            lateinit var dialog: AiPersonaAvatarCropDialog
            await("crop editor") {
                val fragment = editor.childFragmentManager.fragments.filterIsInstance<AiPersonaAvatarCropDialog>().singleOrNull()
                if (fragment?.dialog?.findViewById<SeekBar>(R.id.avatar_zoom)?.isEnabled == true) {
                    dialog = fragment
                    true
                } else false
            }
            assertEquals(1, monitor.hits)
            return dialog
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun confirmCrop(fragment: AiPersonaAvatarCropDialog) {
        val alert = fragment.requireDialog() as AlertDialog
        assertTrue(alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick())
    }

    private fun dragLeft(view: View) {
        val start = SystemClock.uptimeMillis()
        val x = view.width / 2f
        val y = view.height / 2f
        listOf(MotionEvent.ACTION_DOWN to x, MotionEvent.ACTION_MOVE to x * 0.65f,
            MotionEvent.ACTION_MOVE to x * 0.35f, MotionEvent.ACTION_UP to x * 0.35f
        ).forEachIndexed { index, (action, position) ->
            val event = MotionEvent.obtain(start, start + 25L * index, action, position, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun assertColor(expected: Int, actual: Int) {
        assertTrue(abs(Color.red(expected) - Color.red(actual)) < 30)
        assertTrue(abs(Color.green(expected) - Color.green(actual)) < 30)
        assertTrue(abs(Color.blue(expected) - Color.blue(actual)) < 30)
    }

    private fun openEditor(
        scenario: ActivityScenario<AiPersonaManageActivity>,
        persona: AiPersona
    ): AiPersonaEditDialog {
        lateinit var manager: FragmentManager
        scenario.onActivity {
            manager = it.supportFragmentManager
            it.edit(persona)
        }
        return awaitEditor(manager)
    }

    private fun awaitEditor(manager: FragmentManager): AiPersonaEditDialog {
        lateinit var editor: AiPersonaEditDialog
        await("persona editor") {
            val dialog = manager.fragments.filterIsInstance<AiPersonaEditDialog>().singleOrNull()
            if (dialog?.view?.findViewById<View>(R.id.choose_avatar)?.isEnabled == true) {
                editor = dialog
                true
            } else false
        }
        return editor
    }

    private fun save(editor: AiPersonaEditDialog) {
        val toolbar = editor.requireView().findViewById<Toolbar>(R.id.tool_bar)
        assertTrue(toolbar.menu.performIdentifierAction(R.id.menu_save, 0))
    }

    private fun assertCenteredChatHeader(chat: View) {
        fun bounds(viewId: Int) = Rect().also {
            val view = chat.findViewById<View>(viewId)
            assertTrue(view.resources.getResourceEntryName(viewId), view.getGlobalVisibleRect(it))
        }

        val bar = bounds(R.id.agent_chat_header)
        val avatar = bounds(R.id.agent_title_avatar)
        val name = bounds(R.id.tv_agent_persona)
        val back = bounds(R.id.agent_back_to_contacts)
        val options = bounds(R.id.agent_chat_options)
        assertTrue(abs(bar.centerX() - avatar.centerX()) <= 1)
        assertTrue(abs(bar.centerX() - name.centerX()) <= 1)
        assertEquals(options.top, back.top)
        assertEquals(options.width(), back.width())
        assertEquals(options.height(), back.height())
        val backButton = chat.findViewById<ImageView>(R.id.agent_back_to_contacts)
        val expectedArrow = checkNotNull(backButton.context.getDrawable(R.drawable.ic_arrow_back))
        val expectedIcon = expectedArrow.toBitmap().extractAlpha()
        val backIcon = backButton.drawable.toBitmap().extractAlpha()
        assertTrue("The back button should display the back arrow", expectedIcon.sameAs(backIcon))
        assertTrue(name.top < avatar.bottom && avatar.bottom < name.centerY())
        assertTrue(chat.findViewById<View>(R.id.agent_title_avatar).z > chat.findViewById<View>(R.id.tv_agent_persona).z)
        assertTrue(back.right <= name.left && name.right <= options.left)
    }

    private fun tapChatHeader(activity: MainActivity, viewId: Int) {
        instrumentation.runOnMainSync {
            val target = activity.findViewById<View>(viewId)
            val location = IntArray(2).also(target::getLocationInWindow)
            val x = location[0] + target.width / 2f
            val y = location[1] + target.height / 2f
            val downTime = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                try {
                    assertTrue(activity.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
        }
    }

    private fun AgentContactAvatar?.hasPhoto() =
        this != null && text.isEmpty() && background != null && background !is GradientDrawable

    private fun createPhoto(file: File) {
        val bitmap = Bitmap.createBitmap(400, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(39, 62, 125))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 204, 116) }
        canvas.drawCircle(215f, 115f, 67f, paint)
        paint.color = Color.rgb(122, 187, 232)
        canvas.drawCircle(166f, 170f, 32f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun await(step: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out: $step")
    }

    companion object {
        private const val GIF_FIXTURE =
            "R0lGODlhIAAQAIEAACDEWOUxSAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAEAAAACwAAAAAIAAQAAAISAADCBxIsGAAAAgTKlwIwKDDgQwjJnz4UKJEig4tRsRoUCNDjgU9LgRJUKRCkhBNIkQpUOVKli4bwnTJ8iDNmSprxtR5E2XMgAAh+QQBFgACACwQAAAAEAAQAIHlMUg7hugAAAAAAAAIHQADCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFgQEBADs="
    }
}
