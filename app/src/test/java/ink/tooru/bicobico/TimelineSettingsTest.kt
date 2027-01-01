package ink.tooru.bicobico.data

import android.content.SharedPreferences
import ink.tooru.bicobico.content.FieldControl
import ink.tooru.bicobico.content.PlaybackOptions
import ink.tooru.bicobico.content.VideoFraming
import ink.tooru.bicobico.content.GestureMode
import ink.tooru.bicobico.content.GestureGuidePage
import ink.tooru.bicobico.content.ThemeGuideState
import ink.tooru.bicobico.content.ThemeMode
import ink.tooru.bicobico.content.GestureSettings
import ink.tooru.bicobico.content.WheelDelay
import ink.tooru.bicobico.content.WheelDistance
import ink.tooru.bicobico.content.StereoDanmaku
import ink.tooru.bicobico.player.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class TimelineSettingsTest {
    // Exercise the production preference keys and defaults without loading the Android framework.
    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String,Any?>()
        val editor = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences.Editor::class.java)) { proxy,method,args ->
            when {
                method.name.startsWith("put") -> values[args[0] as String] = args[1]
                method.name == "remove" -> values.remove(args[0] as String)
                method.name == "apply" -> return@newProxyInstance null
                else -> error(method.name)
            }
            proxy
        }
        return Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
            when {
                method.name == "edit" -> editor
                method.name == "contains" -> values.containsKey(args[0] as String)
                method.name.startsWith("get") -> values[args[0] as String] ?: args[1]
                else -> error(method.name)
            }
        } as SharedPreferences
    }

    @Test fun themeGuideWaitsForExplicitChoiceBeforeAllowingLoginPrompt() {
        val prefs = preferences()
        val guide = ThemeGuideState(prefs)
        assertTrue(guide.visible)
        assertNull(guide.selected)
        guide.continueToApp()
        assertTrue(guide.visible)
        assertNull(prefs.getString("themeMode",null))
        assertTrue(ThemeGuideState(prefs).visible)

        for (mode in listOf(ThemeMode.DAY,ThemeMode.NIGHT,ThemeMode.AUTO)) {
            guide.choose(mode)
            assertEquals(mode,guide.selected)
            assertEquals(mode.name,prefs.getString("themeMode",null))
            assertTrue(guide.visible)
            assertFalse(ThemeGuideState(prefs).visible)
        }
        guide.continueToApp()
        assertFalse(guide.visible)
    }

    @Test fun wheelPreferencesSurviveSwitchingBackToTraditional() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertEquals(GestureSettings(GestureMode.WHEEL,WheelDelay.FAST,WheelDistance.MEDIUM),options.gestures)
        assertEquals(200L,options.gestures.delay.millis)
        val wheel = GestureSettings(GestureMode.WHEEL,WheelDelay.MEDIUM,WheelDistance.LONG)
        options.changeGestures(wheel)
        assertEquals(wheel,PlaybackOptions(prefs).gestures)
        options.changeGestures(wheel.copy(mode = GestureMode.TRADITIONAL))
        assertEquals(wheel.copy(mode = GestureMode.TRADITIONAL),PlaybackOptions(prefs).gestures)
        options.changeGestures(GestureSettings())
        assertEquals(GestureMode.WHEEL,PlaybackOptions(prefs).gestures.mode)
    }

    @Test fun firstChoiceRoutesToSettingsOrPracticeAndIsRememberedPerViewer() {
        val prefs = preferences()
        prefs.edit().putBoolean("wheelGuideShown",true).putString("wheelDelay","SLOW").apply()
        val options = PlaybackOptions(prefs)
        assertEquals(GestureGuidePage.CHOOSE,options.guidePage)
        options.chooseGestureMode(GestureMode.TRADITIONAL)
        assertEquals(GestureGuidePage.SETTINGS,options.guidePage)
        val reopened = PlaybackOptions(prefs)
        assertEquals(GestureGuidePage.SETTINGS,reopened.guidePage)
        assertEquals(GestureMode.TRADITIONAL,reopened.gestures.mode)
        reopened.chooseGestureMode(GestureMode.WHEEL)
        assertEquals(GestureGuidePage.PRACTICE,reopened.guidePage)
        assertEquals(GestureGuidePage.PRACTICE,PlaybackOptions(prefs).guidePage)
        assertEquals(WheelDelay.SLOW,PlaybackOptions(prefs).gestures.delay)
        val other = PlaybackOptions(preferences())
        assertEquals(GestureGuidePage.CHOOSE,other.guidePage)
        other.chooseGestureMode(GestureMode.WHEEL)
        assertEquals(GestureGuidePage.PRACTICE,other.guidePage)
    }

    @Test fun controlsStayVisibleByDefaultAndRememberVisibility() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertFalse(options.autoHideControls)
        options.changeAutoHideControls(true)
        val reopened = PlaybackOptions(prefs)
        assertTrue(reopened.autoHideControls)
        reopened.changeAutoHideControls(false)
        assertFalse(PlaybackOptions(prefs).autoHideControls)
    }

    @Test fun sidePanelsDefaultToFullHeightAndRememberHalfHeightAcrossControlModes() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertFalse(options.matchPictureHeight)
        options.changeSidePanelHeight(true)
        assertTrue(options.matchPictureHeight)
        options.changeAutoHideControls(true)
        val reopened = PlaybackOptions(prefs)
        reopened.changeAutoHideControls(false)
        assertTrue(reopened.matchPictureHeight)
        reopened.changeSidePanelHeight()
        assertFalse(PlaybackOptions(prefs).matchPictureHeight)
    }

    @Test fun displayModePersistsPerViewerButPictureRatioIsWindowLocal() {
        val prefs = preferences()
        assertEquals(PictureFit.FIT,VideoFraming(prefs).fit)
        for (fit in listOf(PictureFit.STRETCH,PictureFit.CROP,PictureFit.FIT)) {
            val frame = VideoFraming(prefs)
            frame.ratio = PictureRatio.CLASSIC
            frame.changeFit(fit)
            assertEquals(fit,frame.fit)
            val reopened = VideoFraming(prefs)
            assertEquals(fit,reopened.fit)
            assertEquals(PictureRatio.AUTO,reopened.ratio)
            assertEquals(PictureFit.FIT,VideoFraming(preferences()).fit)
        }
        prefs.edit().putString("pictureFit","unknown").apply()
        assertEquals(PictureFit.FIT,VideoFraming(prefs).fit)
    }

    @Test fun automaticQualityAndSpatialAudioRespectSavedChoices() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertEquals(AudioQuality.AUTO,options.audioQuality)
        assertEquals(AudioMode.NATIVE,options.audioMode)
        assertEquals(AudioBalance.PRESERVE,options.balance)
        assertEquals(SoundPreset.ORIGINAL,options.sound.preset)
        assertFalse(options.sound.needsProcessing)
        prefs.edit().putBoolean("spatialAudio",true).apply()
        assertEquals(AudioMode.OBJECT,PlaybackOptions(prefs).audioMode)
        prefs.edit().putBoolean("spatialAudio",false).apply()
        assertEquals(AudioMode.OFF,PlaybackOptions(prefs).audioMode)
        options.audioQuality = AudioQuality.HIGH
        options.audioMode = AudioMode.AMBIENT
        options.save()
        val reopened = PlaybackOptions(prefs)
        assertEquals(AudioQuality.HIGH,reopened.audioQuality)
        assertEquals(AudioMode.AMBIENT,reopened.audioMode)
    }

    @Test fun cinemaSlidersWorkIndependentlyAndKeepTheirValuesAcrossReopens() {
        val prefs = preferences()
        val opts = PlaybackOptions(prefs)
        opts.audioMode = AudioMode.OBJECT
        val sliders = FieldControl.entries.associateWith { it.sliderChange(opts) }
        val rear = sliders.getValue(FieldControl.REAR)
        rear(.84f)
        sliders.getValue(FieldControl.SURROUND)(.73f)
        rear(.94f)
        assertEquals(.94f,opts.cinema.rear,0f)
        assertEquals(.73f,opts.cinema.surround,0f)

        opts.cinema = opts.cinema.copy(bass = true,contrast = false,compensate = false)
        for ((control,value) in listOf(FieldControl.WIDTH to .41f,FieldControl.HEIGHT to .56f,
            FieldControl.VOICE to .67f,FieldControl.ROOM to .22f)) {
            sliders.getValue(control)(value)
            assertEquals(value,control.value(opts.cinema),0f)
        }
        val expected = Cinema(width = .41f,surround = .73f,rear = .94f,height = .56f,
            dialogue = .67f,room = .22f,bass = true,contrast = false,compensate = false)
        assertEquals(expected,opts.cinema)
        opts.save()
        assertEquals(expected,PlaybackOptions(prefs).cinema)
        opts.cinema = opts.cinema.defaultField()
        rear(.32f)
        assertEquals(Cinema(rear = .32f),opts.cinema)
        opts.cinema = opts.cinema.copy(enabled = false)
        rear(.64f)
        assertEquals(Cinema(enabled = false,rear = .32f),opts.cinema)
    }

    @Test fun cinemaSliderLabelsShowTheActualAngleGainAndLevels() {
        val mix = Cinema(width = .7f,surround = .73f,rear = .34f,height = .56f,dialogue = .67f,room = .22f)
        assertEquals("±30°",FieldControl.WIDTH.label(mix))
        assertEquals("135%",FieldControl.REAR.label(mix))
        assertEquals("73%",FieldControl.SURROUND.label(mix))
        assertEquals("56%",FieldControl.HEIGHT.label(mix))
        assertEquals("67%",FieldControl.VOICE.label(mix))
        assertEquals("22%",FieldControl.ROOM.label(mix))
    }

    @Test fun nativeModeKeepsBoostAndBalanceAcrossReopens() {
        val prefs = preferences()
        prefs.edit().putString("audioMode",AudioMode.NATIVE.name).putFloat("volume",2.5f).apply()
        val options = PlaybackOptions(prefs)
        assertEquals(AudioMode.NATIVE,options.audioMode)
        assertEquals(2f,options.volume.floatValue,0f)
        assertEquals(AudioBalance.PRESERVE,options.balance)
        options.volume.floatValue = 1.6f
        options.balance = AudioBalance.NORMALIZE
        options.save()
        val restored = PlaybackOptions(prefs)
        assertEquals(1.6f,restored.volume.floatValue,0f)
        assertEquals(AudioBalance.NORMALIZE,restored.balance)
    }

    @Test fun originalAndPreserveAreDefaultsAndResetTargetsForEveryMode() {
        val prefs = preferences()
        fun verifyDefaults(options: PlaybackOptions) {
            assertEquals(AudioMode.NATIVE,options.audioMode)
            for (mode in AudioMode.entries) {
                options.audioMode = mode
                assertEquals(SoundPreset.ORIGINAL,options.sound.preset)
                assertEquals(SoundTuning.flat,options.sound.tuning)
                assertEquals(AudioBalance.PRESERVE,options.balance)
                assertFalse(options.sound.needsProcessing)
            }
        }
        val opts = PlaybackOptions(prefs)
        verifyDefaults(opts)
        for (mode in AudioMode.entries) {
            opts.audioMode = mode
            opts.sound.select(SoundPreset.WARM)
            opts.balance = AudioBalance.DYNAMIC
        }
        opts.save()
        val restored = PlaybackOptions(prefs)
        for (mode in AudioMode.entries) {
            restored.audioMode = mode
            assertEquals(SoundPreset.WARM,restored.sound.preset)
            assertEquals(AudioBalance.DYNAMIC,restored.balance)
        }
        restored.audioMode = AudioMode.OBJECT
        restored.resetSounds()
        restored.save()
        verifyDefaults(restored)
        verifyDefaults(PlaybackOptions(prefs))
    }

    @Test fun retiredNightPresetFallsBackWithoutLosingCustomEq() {
        val prefs = preferences()
        prefs.edit().putString("sound.OBJECT.preset","NIGHT").putBoolean("sound.OBJECT.night",true)
            .putBoolean("sound.OBJECT.custom",true).putInt("sound.OBJECT.eq.125",4).apply()
        val opts = PlaybackOptions(prefs)
        opts.audioMode = AudioMode.OBJECT
        assertEquals(SoundPreset.ORIGINAL,opts.sound.preset)
        opts.sound.select(SoundPreset.CUSTOM)
        assertEquals(4,opts.sound.tuning.eq[2])
        opts.save()
        assertFalse(prefs.getBoolean("sound.OBJECT.night",false))
    }

    @Test fun retiredProtectionIsIgnoredAndClearedInEveryModeWithoutChangingSavedChoices() {
        for (mode in AudioMode.entries) for (balance in AudioBalance.entries) {
            val prefs = preferences()
            val prefix = "sound.${mode.name}."
            prefs.edit().putString("audioMode",mode.name)
                .putBoolean(prefix+"protectDynamics",true)
                .putString(prefix+"balance",balance.name)
                .putString(prefix+"preset","CUSTOM").putBoolean(prefix+"custom",true)
                .putInt(prefix+"eq.125",3).apply()
            val options = PlaybackOptions(prefs)
            assertEquals(balance,options.balance)
            assertEquals(3,options.sound.tuning.eq[2])
            options.save()
            assertFalse(prefs.contains(prefix+"protectDynamics"))
            val reopened = PlaybackOptions(prefs)
            assertEquals(mode,reopened.audioMode)
            assertEquals(balance,reopened.balance)
            assertEquals(3,reopened.sound.tuning.eq[2])
        }
    }

    @Test fun manualDialogueAndDrumsStayWithTheirOutputModeAndResetWithoutLosingBalance() {
        val prefs = preferences()
        prefs.edit().putBoolean("sound.NATIVE.custom",true).putString("sound.NATIVE.preset","CUSTOM")
            .putInt("sound.NATIVE.eq.125",2).apply()
        val options = PlaybackOptions(prefs)
        options.audioMode = AudioMode.NATIVE
        val sound = options.sound
        assertEquals(0,sound.tuning.dialogue)
        assertEquals(0,sound.tuning.punch)
        sound.balance = AudioBalance.OFF
        sound.edit { it.copy(dialogue = -37) }
        sound.edit { it.copy(punch = 61) }
        sound.select(SoundPreset.REFERENCE)
        assertEquals(20,sound.tuning.dialogue)
        assertEquals(15,sound.tuning.punch)
        options.audioMode = AudioMode.OBJECT
        assertEquals(0,options.sound.tuning.punch)
        options.save()
        val restored = PlaybackOptions(prefs)
        restored.audioMode = AudioMode.NATIVE
        assertEquals(SoundPreset.REFERENCE,restored.sound.preset)
        restored.sound.select(SoundPreset.CUSTOM)
        assertEquals(2,restored.sound.tuning.eq[2])
        assertEquals(-37,restored.sound.tuning.dialogue)
        assertEquals(61,restored.sound.tuning.punch)
        restored.sound.resetTone()
        assertEquals(AudioBalance.OFF,restored.balance)
        assertEquals(SoundTuning.flat,restored.sound.tuning)
    }

    @Test fun resetSingleBandPreservesOtherBandsAndToneAfterReopen() {
        val prefs = preferences()
        val opts = PlaybackOptions(prefs)
        val sound = opts.sound
        val before = SoundPreset.WARM.tuning.copy(eq = List(10) { it+1 },width = 127,pan = -9)
        sound.edit { before }
        sound.setBand(4,SoundTuning.flatEq[4])
        val expected = before.copy(eq = listOf(1,2,3,4,0,6,7,8,9,10))
        assertEquals(expected,sound.tuning)
        opts.save()
        assertEquals(expected,PlaybackOptions(prefs).sound.tuning)
    }

    @Test fun presetsAndSuccessiveManualEditsSurviveModeSwitchAndReopen() {
        val prefs = preferences()
        val opts = PlaybackOptions(prefs)
        opts.audioMode = AudioMode.NATIVE
        opts.balance = AudioBalance.OFF
        opts.sound.select(SoundPreset.ORIGINAL)
        assertFalse(opts.sound.needsProcessing)
        opts.sound.select(SoundPreset.WARM)
        assertTrue(opts.sound.needsProcessing)
        val native = opts.sound
        val first = { v: Int -> native.edit { it.copy(bass = v) } }
        val second = { v: Int -> native.edit { it.copy(brightness = v) } }
        first(67)
        second(-9)
        first(68)
        native.edit { it.copy(eq = List(10) { i -> i-4 },width = 143,pan = -23) }
        val custom = SoundPreset.WARM.tuning.copy(bass = 68,brightness = -9,
            eq = List(10) { it-4 },width = 143,pan = -23)
        assertEquals(SoundPreset.CUSTOM,native.preset)
        assertEquals(custom,native.tuning)
        native.select(SoundPreset.CLEAR)
        opts.audioMode = AudioMode.OFF
        assertEquals(SoundTuning.flat,opts.sound.tuning)
        opts.sound.select(SoundPreset.CINEMA)
        opts.audioMode = AudioMode.AMBIENT
        opts.sound.select(SoundPreset.MUSIC)
        opts.audioMode = AudioMode.OBJECT
        opts.sound.select(SoundPreset.ANIME)
        opts.save()
        val reopened = PlaybackOptions(prefs)
        for ((mode,preset) in mapOf(AudioMode.NATIVE to SoundPreset.CLEAR,AudioMode.OFF to SoundPreset.CINEMA,
                AudioMode.AMBIENT to SoundPreset.MUSIC,AudioMode.OBJECT to SoundPreset.ANIME)) {
            reopened.audioMode = mode
            assertEquals(preset,reopened.sound.preset)
            assertEquals(if (mode == AudioMode.NATIVE) AudioBalance.OFF else AudioBalance.PRESERVE,reopened.balance)
        }
        reopened.audioMode = AudioMode.NATIVE
        reopened.sound.select(SoundPreset.CUSTOM)
        assertEquals(custom,reopened.sound.tuning)
        reopened.sound.resetTone()
        assertFalse(reopened.sound.needsProcessing)
        reopened.save()
        val reset = PlaybackOptions(prefs)
        reset.sound.select(SoundPreset.CUSTOM)
        assertEquals(SoundTuning.flat,reset.sound.tuning)
        reset.audioMode = AudioMode.OBJECT
        assertEquals(SoundPreset.ANIME,reset.sound.preset)
    }

    @Test fun legacySharedCinemaAndBalanceSeedIndependentModesAndRejectLateEvents() {
        val prefs = preferences()
        prefs.edit().putString("audioBalance","OFF").putFloat("cinemaRear",.28f).apply()
        val opts = PlaybackOptions(prefs)
        for (mode in AudioMode.entries) {
            opts.audioMode = mode
            assertEquals(AudioBalance.OFF,opts.balance)
        }
        opts.audioMode = AudioMode.AMBIENT
        val slide = FieldControl.REAR.sliderChange(opts)
        slide(.65f)
        opts.balance = AudioBalance.NORMALIZE
        opts.audioMode = AudioMode.OBJECT
        slide(.91f)
        assertEquals(.28f,opts.cinema.rear,0f)
        opts.save()
        val restored = PlaybackOptions(prefs)
        assertEquals(.28f,restored.cinema.rear,0f)
        assertEquals(AudioBalance.OFF,restored.balance)
        restored.audioMode = AudioMode.AMBIENT
        assertEquals(.65f,restored.cinema.rear,0f)
        assertEquals(AudioBalance.NORMALIZE,restored.balance)
        restored.resetSounds()
        restored.save()
        val reset = PlaybackOptions(prefs)
        for (mode in AudioMode.entries) {
            reset.audioMode = mode
            assertEquals(AudioBalance.PRESERVE,reset.balance)
            if (mode.spatial) assertEquals(Cinema(),reset.cinema)
        }
    }

    @Test fun preserveIsTheDefaultAndSavedChoicesTakePriority() {
        val prefs = preferences()
        assertEquals(AudioBalance.PRESERVE,PlaybackOptions(prefs).balance)
        prefs.edit().putString("audioBalance","unknown").apply()
        assertEquals(AudioBalance.PRESERVE,PlaybackOptions(prefs).balance)
        for (mode in AudioBalance.entries) {
            val options = PlaybackOptions(prefs)
            options.balance = mode
            options.save()
            assertEquals(mode,PlaybackOptions(prefs).balance)
        }
    }

    @Test fun danmakuDefaultsApplyOnlyToUnsetPreferences() {
        val prefs = preferences()
        val opts = PlaybackOptions(prefs)
        assertTrue(opts.spatialDan)
        assertEquals(.8f,opts.alpha.floatValue,0f)
        assertEquals(21f,opts.font.floatValue,0f)
        assertEquals(6,opts.lines.intValue)
        opts.alpha.floatValue = .85f
        opts.font.floatValue = 23f
        opts.lines.intValue = 4
        opts.dan.value = false
        opts.save()
        val restored = PlaybackOptions(prefs)
        assertTrue(restored.spatialDan)
        assertEquals(.85f,restored.alpha.floatValue,0f)
        assertEquals(23f,restored.font.floatValue,0f)
        assertEquals(4,restored.lines.intValue)
        assertFalse(restored.convert)
        assertFalse(restored.dan.value)
        restored.spatialDan = false
        restored.save()
        assertFalse(PlaybackOptions(prefs).spatialDan)
    }

    @Test fun stereoDanmakuOnlyChangesTheDisplayedOpacity() {
        val prefs = preferences()
        val opts = PlaybackOptions(prefs)
        assertEquals(StereoDanmaku.KEEP,opts.stereoDanmaku)
        opts.alpha.floatValue = .7f
        opts.convert = true
        assertEquals(.7f,opts.danmakuOpacity(true),0f)
        opts.stereoDanmaku = StereoDanmaku.DIM
        repeat(3) {
            assertEquals(.35f,opts.danmakuOpacity(true),0f)
            assertEquals(.7f,opts.danmakuOpacity(false),0f)
        }
        opts.save()
        val reopened = PlaybackOptions(prefs)
        assertEquals(StereoDanmaku.DIM,reopened.stereoDanmaku)
        assertEquals(.7f,reopened.alpha.floatValue,0f)
        reopened.stereoDanmaku = StereoDanmaku.HIDE
        assertEquals(0f,reopened.danmakuOpacity(true),0f)
        reopened.save()
        val hidden = PlaybackOptions(prefs)
        assertTrue(hidden.dan.value)
        assertTrue(hidden.convert)
        assertEquals(StereoDanmaku.HIDE,hidden.stereoDanmaku)
        // Conversion can stop on playback failure while its saved switch stays on.
        assertEquals(.7f,hidden.danmakuOpacity(false),0f)
        hidden.resetStereo()
        assertEquals(StereoDanmaku.KEEP,hidden.stereoDanmaku)
        assertEquals(.7f,hidden.danmakuOpacity(true),0f)
    }

    @Test fun stereoDanmakuNeverEnablesDisabledCommentsOrRestoresStaleSettings() {
        val prefs = preferences()
        prefs.edit().putString("stereoDanmaku","unknown").putBoolean("dan",false).apply()
        val opts = PlaybackOptions(prefs)
        assertEquals(StereoDanmaku.KEEP,opts.stereoDanmaku)
        for (mode in StereoDanmaku.entries) {
            opts.stereoDanmaku = mode
            assertEquals(0f,opts.danmakuOpacity(true),0f)
            assertEquals(0f,opts.danmakuOpacity(false),0f)
        }
        opts.dan.value = true
        opts.stereoDanmaku = StereoDanmaku.DIM
        opts.alpha.floatValue = .15f
        assertEquals(.075f,opts.danmakuOpacity(true),0f)
        opts.alpha.floatValue = .9f
        assertEquals(.45f,opts.danmakuOpacity(true),0f)
        assertEquals(.9f,opts.danmakuOpacity(false),0f)
    }

    @Test fun stereoDefaultsOffAndRemembersExplicitChoice() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertFalse(options.convert)
        options.convert = true
        options.save()
        val restored = PlaybackOptions(prefs)
        assertTrue(restored.convert)
        restored.convert = false
        restored.save()
        assertFalse(PlaybackOptions(prefs).convert)
    }

    @Test fun retiredStereoChoiceDoesNotOverrideOptOutOrTuning() {
        for (mode in listOf("ORIGINAL","PLANE","FILL","COMBINED")) {
            val prefs = preferences()
            prefs.edit().putString("stereoMode",mode).putBoolean("stereo",false)
                .putFloat("stereoDisparity",.0131f).putFloat("stereoDepth",1.2f)
                .putFloat("stereoPop",-.1f).apply()
            val options = PlaybackOptions(prefs)
            options.save()
            assertNull(prefs.getString("stereoMode",null))
            val restored = PlaybackOptions(prefs)
            assertFalse(restored.convert)
            assertEquals(.0131f,restored.tuning.disparity,0f)
            assertEquals(1.2f,restored.tuning.depth,0f)
            assertEquals(-.1f,restored.tuning.pop,0f)
        }
    }

    @Test fun automaticTopBarIsDefaultAndReplacesControlsWithoutOverwritingOtherChoices() {
        val prefs = preferences()
        assertEquals(TopBarMode.AUTO,PlaybackOptions(prefs).timeline.top)
        prefs.edit().putString("topBar","CONTROLS").apply()
        val restored = PlaybackOptions(prefs)
        assertEquals(TopBarMode.AUTO,restored.timeline.top)
        restored.save()
        assertEquals("AUTO",prefs.getString("topBar",null))
        for (mode in TopBarMode.entries) {
            prefs.edit().putString("topBar",mode.name).apply()
            assertEquals(mode,PlaybackOptions(prefs).timeline.top)
        }
    }

    @Test fun labelSwitchPersistsIndependentlyOfTopBarMode() {
        val prefs = preferences()
        assertTrue(PlaybackOptions(prefs).showTopLabels)
        val chapter = VideoMark(MarkSource.UP,MarkKind.CHAPTER,0,80000,"启航")
        for (mode in TopBarMode.entries) {
            val options = PlaybackOptions(prefs)
            options.timeline = options.timeline.copy(top = mode)
            options.save()
            for (enabled in listOf(false,true)) {
                options.changeTopLabels(enabled)
                val restored = PlaybackOptions(prefs)
                assertEquals(enabled,restored.showTopLabels)
                assertEquals(mode,restored.timeline.top)
                val timeline = VideoTimeline(listOf(chapter),restored.timeline,100000)
                assertEquals(mode != TopBarMode.OFF,timeline.showTopBar)
                assertEquals(listOf(chapter),timeline.labelMarks)
            }
        }
    }

    @Test fun editingAndDisablingCommunitySourcesSurvivesReopeningAndMasterToggle() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertEquals(CommunitySource.builtIns,options.communitySources)
        val added = CommunitySource("备用",requireNotNull(sourceEndpoint("https://mirror.example.org")))
        options.changeCommunitySources(options.communitySources + added)
        val restored = PlaybackOptions(prefs)
        assertEquals(CommunitySource.builtIns + added,restored.communitySources)
        val edited = CommunitySource("自建",requireNotNull(sourceEndpoint("https://api.example.org/private")),false)
        restored.changeCommunitySources(listOf(edited,added))
        restored.timeline = restored.timeline.copy(community = SkipPolicy(enabled = true))
        restored.save()
        val reopened = PlaybackOptions(prefs)
        assertEquals(listOf(edited,added),reopened.communitySources)
        assertEquals(listOf(added.endpoint),enabledEndpoints(reopened.communitySources,reopened.timeline.community.enabled))
        reopened.changeCommunitySources(listOf(edited,added.copy(enabled = false)))
        assertTrue(enabledEndpoints(PlaybackOptions(prefs).communitySources,true).isEmpty())
        assertTrue(enabledEndpoints(options.communitySources,false).isEmpty())
    }

    @Test fun oldListsGetOnlyMissingNodesAndEditsAreNotRevertedOnNextLaunch() {
        val prefs = preferences()
        val primary = CommunitySource.default.copy(name = "原来的名称")
        val manual = CommunitySource.backup.copy(name = "手动添加",enabled = false)
        prefs.edit().putString("communitySources",encodeSources(listOf(primary,manual))).apply()
        val options = PlaybackOptions(prefs)
        assertEquals(5,options.communitySources.size)
        assertEquals(listOf(primary,manual),options.communitySources.take(2))
        assertEquals(listOf(primary),options.communitySources.filter { it.enabled })
        val replacement = CommunitySource("自建",requireNotNull(sourceEndpoint("https://mine.example.org")))
        val changed = options.communitySources.map { if (it == manual) replacement else it }
        options.changeCommunitySources(changed)
        assertEquals(changed,PlaybackOptions(prefs).communitySources)
        val disabled = encodeSources(listOf(primary.copy(enabled = false)))
        assertTrue(decodeSources(disabled,upgrade = true).none { it.enabled })
        val custom = decodeSources(encodeSources(listOf(replacement)),upgrade = true)
        assertEquals(listOf(replacement),custom.filter { it.enabled })
        assertFalse(custom.any { it.endpoint == primary.endpoint })
    }

    @Test fun communityStartsEnabledAndRespectsSavedOptOut() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertTrue(options.timeline.community.enabled)
        assertTrue(enabledEndpoints(options.communitySources,options.timeline.community.enabled).isNotEmpty())
        options.timeline = options.timeline.copy(community = options.timeline.community.copy(enabled = false))
        options.save()
        val reopened = PlaybackOptions(prefs)
        assertFalse(reopened.timeline.community.enabled)
        assertTrue(enabledEndpoints(reopened.communitySources,reopened.timeline.community.enabled).isEmpty())
    }

    @Test fun communityDefaultsToNoActionAndPersistsEachModeIndependently() {
        val prefs = preferences()
        assertEquals(SkipMode.NONE,PlaybackOptions(prefs).timeline.community.mode)
        assertEquals(SkipMode.AUTO,PlaybackOptions(prefs).timeline.official.mode)
        prefs.edit().putBoolean("skipCommunity",true).putBoolean("skipCommunityAuto",true)
            .putBoolean("skipOfficialAuto",false).apply()
        assertEquals(SkipMode.NONE,PlaybackOptions(prefs).timeline.community.mode)
        prefs.edit().putBoolean("skipCommunityAuto",false).apply()
        val options = PlaybackOptions(prefs)
        assertEquals(SkipMode.REMIND,options.timeline.community.mode)
        for (mode in SkipMode.entries) {
            options.timeline = options.timeline.copy(community = SkipPolicy(true,mode,true,8))
            options.save()
            val saved = PlaybackOptions(prefs).timeline
            assertEquals(options.timeline.community,saved.community)
            assertEquals(SkipMode.REMIND,saved.official.mode)
        }
    }

    @Test fun officialNoActionPersistsIndependentlyOfCommunityMode() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        options.timeline = options.timeline.copy(
            official = SkipPolicy(true,SkipMode.NONE,true,8),
            community = SkipPolicy(true,SkipMode.REMIND),preferCommunity = true)
        options.save()
        assertEquals(options.timeline,PlaybackOptions(prefs).timeline)
    }

    @Test fun everySettingRoundTripsIndependently() {
        val prefs = preferences()
        val options = PlaybackOptions(prefs)
        assertEquals(TimelineOptions(),options.timeline)
        val chosen = TimelineOptions(chapters = false,top = TopBarMode.ALWAYS,
            official = SkipPolicy(false,SkipMode.REMIND,true,2),community = SkipPolicy(true,SkipMode.AUTO,false,12),
            preferCommunity = true,categories = setOf(MarkKind.OUTRO,MarkKind.HIGHLIGHT))
        options.timeline = chosen
        options.save()
        assertEquals(chosen,PlaybackOptions(prefs).timeline)
        options.timeline = chosen.copy(top = TopBarMode.OFF,categories = emptySet())
        options.save()
        assertEquals(options.timeline,PlaybackOptions(prefs).timeline)
    }

    @Test fun guestOrSyncOffGetsCurrentPartAndCloudReadsAreReusedOnlyForMatchingBvAndCid() = runBlocking {
        val first = Clip("视频","","","BVdemo",cid = 42)
        val requests = mutableListOf<String>()
        suspend fun load(part: Clip): JSONObject {
            requests += part.key
            return JSONObject("""{"view_points":[{"from":0,"to":60,"content":"${part.key}"}]}""")
        }
        val guest = chaptersFor(first,null,::load)
        val cached = PartChapters(first.bvid,first.cid,guest)
        assertSame(guest,chaptersFor(first,cached,::load))
        val second = first.copy(cid = 43)
        assertEquals(second.key,chaptersFor(second,cached,::load).single().title)
        val different = first.copy(bvid = "BVother")
        assertEquals(different.key,chaptersFor(different,cached,::load).single().title)
        assertTrue(chaptersFor(first.copy(room = 1),null,::load).isEmpty())
        assertEquals(listOf(first.key,second.key,different.key),requests)
    }
}
