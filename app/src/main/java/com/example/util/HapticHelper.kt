package com.example.util

import android.view.HapticFeedbackConstants
import android.view.View

object HapticHelper {
  fun lightTap(view: View) {
    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
  }

  fun success(view: View) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
      view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    } else {
      view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
  }
}
