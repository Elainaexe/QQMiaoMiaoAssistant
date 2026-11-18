package com.miaomiao.assistant.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.miaomiao.assistant.R

/** The author's illustrated story, shared by both editions of the support page. */
object AuthorStorySection {
    fun build(context: Context): View = with(context) {
        val section = HomeDashboard(this).card(getString(R.string.author_story_title))

        fun paragraph(resource: Int) {
            section.addView(UiAnnotations.content(TextView(this).apply {
                text = getString(resource)
                textSize = 15f
                setTextColor(Color.parseColor("#4A3B32"))
                setLineSpacing(dp(5).toFloat(), 1f)
                setPadding(0, dp(8), 0, dp(8))
                setTextIsSelectable(true)
            }))
        }

        fun picture(resource: Int, description: Int) {
            section.addView(ImageView(this).apply {
                setImageResource(resource)
                contentDescription = getString(description)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(12)
            })
        }

        paragraph(R.string.author_story_intro)
        paragraph(R.string.author_story_before_advice)
        picture(R.drawable.author_story_deepseek, R.string.author_story_deepseek_description)
        paragraph(R.string.author_story_discovery)
        picture(R.drawable.author_story_shop, R.string.author_story_shop_description)
        paragraph(R.string.author_story_cleaning)
        paragraph(R.string.author_story_owner)
        paragraph(R.string.author_story_upstairs)
        paragraph(R.string.author_story_video)
        paragraph(R.string.author_story_navigation)
        picture(R.drawable.author_story_hotel, R.string.author_story_hotel_description)
        paragraph(R.string.author_story_directions)
        paragraph(R.string.author_story_closing)
        section
    }
}
