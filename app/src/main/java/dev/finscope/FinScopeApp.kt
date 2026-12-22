package dev.finscope

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.finscope.data.Journal
import javax.inject.Inject

@HiltAndroidApp
class FinScopeApp: Application() {
    @Inject lateinit var journal: Journal
}
