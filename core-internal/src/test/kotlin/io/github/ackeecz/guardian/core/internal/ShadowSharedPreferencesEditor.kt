package io.github.ackeecz.guardian.core.internal

import android.content.SharedPreferences
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector
import java.util.concurrent.atomic.AtomicInteger

/**
 * Counts [SharedPreferences.Editor.commit] calls and can make them fail. [ShadowSharedPreferences] can't do
 * this, because `commit` lives on the editor class, not on `SharedPreferencesImpl`.
 */
@Implements(className = "android.app.SharedPreferencesImpl\$EditorImpl")
@Suppress("ProtectedMemberInFinalClass", "ProtectedInFinal")
internal class ShadowSharedPreferencesEditor {

    @RealObject
    private lateinit var realEditor: SharedPreferences.Editor

    @Implementation
    protected fun commit(): Boolean {
        commitCounter.incrementAndGet()
        if (failCommits) return false
        return reflector(EditorImplReflector::class.java, realEditor).commit()
    }

    companion object {

        private val commitCounter = AtomicInteger()

        /**
         * When `true`, every `commit` returns `false` and writes nothing
         */
        @Volatile
        var failCommits: Boolean = false

        val commitCount: Int get() = commitCounter.get()

        fun reset() {
            commitCounter.set(0)
            failCommits = false
        }
    }
}

@ForType(className = "android.app.SharedPreferencesImpl\$EditorImpl")
private interface EditorImplReflector {

    @Direct
    fun commit(): Boolean
}
