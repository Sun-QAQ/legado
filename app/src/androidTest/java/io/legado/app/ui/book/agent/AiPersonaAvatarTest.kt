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
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.widget.EditText
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.content.FileProvider
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPersona
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AiPersonaAvatarTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun savesPickedPhotoShowsItInChatAndOnlyRemovesItWhenSaved() {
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
            val uri = FileProvider.getUriForFile(context, AppConst.authority, photo)
            val picker = ActivityResultContracts.PickVisualMedia().createIntent(
                context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
            val filter = IntentFilter(requireNotNull(picker.action)).apply {
                picker.type?.let(::addDataType)
                picker.categories?.forEach(::addCategory)
            }
            val result = Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
            ActivityScenario.launch(AiPersonaManageActivity::class.java).use { scenario ->
                val editor = openEditor(scenario, persona)
                val monitor = instrumentation.addMonitor(filter, result, true)
                try {
                    instrumentation.runOnMainSync {
                        assertTrue(editor.requireView().findViewById<View>(R.id.choose_avatar).performClick())
                    }
                    await("avatar preview") {
                        editor.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview).hasPhoto()
                    }
                    assertEquals(1, monitor.hits)
                } finally {
                    instrumentation.removeMonitor(monitor)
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
                assertTrue(photo.delete())

                val cancelled = openEditor(scenario, persona)
                await("saved preview") {
                    cancelled.requireView().findViewById<AgentContactAvatar>(R.id.avatar_preview).hasPhoto()
                }
                instrumentation.runOnMainSync {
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
                    activity.findViewById<AgentContactAvatar>(R.id.agent_title_avatar).hasPhoto() &&
                        activity.findViewById<AgentContactAvatar>(R.id.agent_empty_avatar).hasPhoto()
                }
            }

            ActivityScenario.launch(AiPersonaManageActivity::class.java).use { scenario ->
                val editor = openEditor(scenario, persona)
                await("removal button") { editor.requireView().findViewById<View>(R.id.remove_avatar).isShown }
                instrumentation.runOnMainSync {
                    editor.requireView().findViewById<View>(R.id.remove_avatar).performClick()
                    save(editor)
                }
                await("avatar removed") { !editor.isAdded }
                val updated = requireNotNull(appDb.aiPersonaDao.get(persona.id))
                assertEquals(persona.prompt, updated.prompt)
                assertNull(updated.avatar)
            }
        } finally {
            photo.delete()
            appDb.aiPersonaDao.delete(persona.id)
            prefs.edit().putBoolean(PreferKey.showAi, showAi).apply()
        }
    }

    private fun openEditor(
        scenario: ActivityScenario<AiPersonaManageActivity>,
        persona: AiPersona
    ): AiPersonaEditDialog {
        lateinit var activity: AiPersonaManageActivity
        scenario.onActivity {
            activity = it
            it.edit(persona)
        }
        lateinit var editor: AiPersonaEditDialog
        await("persona editor") {
            val dialog = activity.supportFragmentManager.fragments.filterIsInstance<AiPersonaEditDialog>().singleOrNull()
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
}
