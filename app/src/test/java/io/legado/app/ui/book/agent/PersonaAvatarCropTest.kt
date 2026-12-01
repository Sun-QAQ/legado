package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonaAvatarCropTest {
    @Test
    fun `panning clamps the entire square to the image`() {
        val centered = PersonaAvatarCrop()
        assertEquals(AvatarCropSquare(100f, 0f, 200f), centered.square(400, 200))
        val moved = centered.pan(-900f, 900f, 400, 200, 200f)
        assertEquals(AvatarCropSquare(200f, 0f, 200f), moved.square(400, 200))
        val zoomed = moved.zoomAt(2f, 0f, 0f, 400, 200)
        assertEquals(AvatarCropSquare(250f, 50f, 100f), zoomed.square(400, 200))
    }

    @Test
    fun `pinching keeps the pointed image coordinate in place`() {
        val initial = PersonaAvatarCrop()
        val focused = initial.zoomAt(2f, 0.25f, -0.1f, 400, 200)
        val old = initial.square(400, 200)
        val new = focused.square(400, 200)
        assertEquals(old.left + 0.75f * old.side, new.left + 0.75f * new.side, 0.001f)
        assertEquals(old.top + 0.4f * old.side, new.top + 0.4f * new.side, 0.001f)
        assertEquals(PersonaAvatarCrop.MAX_ZOOM, focused.zoomAt(20f, 0f, 0f, 400, 200).zoom)
    }

    @Test
    fun `stored GIF coordinates round trip and invalid coordinates are rejected`() {
        val gif = AnimatedPersonaAvatar(PersonaAvatarCrop(0.72f, 0.36f, 2.5f), "R0lGODlh")
        assertEquals(gif, AnimatedPersonaAvatar.parse(gif.encode()))
        assertNull(AnimatedPersonaAvatar.parse("UklGRg=="))
        assertNull(AnimatedPersonaAvatar.parse("gif:NaN:0.5:1:R0lGODlh"))
        assertNull(AnimatedPersonaAvatar.parse("gif:0.5:0.5:0:R0lGODlh"))
    }
}
