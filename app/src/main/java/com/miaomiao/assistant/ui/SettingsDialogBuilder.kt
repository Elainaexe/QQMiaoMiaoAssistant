package com.miaomiao.assistant.ui

import android.app.AlertDialog
import android.content.Context
import com.miaomiao.assistant.R

/** Scope the warm settings palette to dialogs without altering callbacks or the home theme. */
class SettingsDialogBuilder(context: Context) : AlertDialog.Builder(context, R.style.Theme_Miaomiao_SettingsDialog)
