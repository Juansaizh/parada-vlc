package com.example

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.background.NotificationHelper
import com.example.ui.ParadaViewModel
import com.example.ui.ParadaVlcApp

class MainActivity : ComponentActivity() {

    private val viewModel: ParadaViewModel by viewModels {
        ParadaViewModel.Factory(application)
    }

    private var deepLinkStopId by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureSeamlessSplashExitAnimation()
        enableEdgeToEdge()
        handleIntent(intent)

        setContent {
            ParadaVlcApp(
                viewModel = viewModel,
                deepLinkStopId = deepLinkStopId,
                onDeepLinkConsumed = { deepLinkStopId = null }
            )
        }
    }

    private fun configureSeamlessSplashExitAnimation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            ObjectAnimator.ofFloat(splashScreenView, View.ALPHA, 1f, 0f).apply {
                duration = 220L
                interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        splashScreenView.remove()
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        splashScreenView.remove()
                    }
                })
                start()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val stopId = intent?.getIntExtra(NotificationHelper.EXTRA_OPEN_STOP_ID, -1) ?: -1
        if (stopId > 0) {
            deepLinkStopId = stopId
        }
    }
}
