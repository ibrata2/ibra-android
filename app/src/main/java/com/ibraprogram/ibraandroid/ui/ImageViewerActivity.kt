package com.ibraprogram.ibraandroid.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.ibraprogram.ibraandroid.R

/** Full-screen screenshots, swipe left / right. Tap to close. */
class ImageViewerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        val start = intent.getIntExtra(EXTRA_INDEX, 0)
        val list = RecyclerView(this)
        list.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        list.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        PagerSnapHelper().attachToRecyclerView(list)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_viewer, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }
            override fun getItemCount() = urls.size
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
                val img = h.itemView as ImageView
                img.load(urls[position]) { crossfade(true) }
                img.setOnClickListener { finish() }
            }
        }
        setContentView(list)
        list.scrollToPosition(start.coerceIn(0, (urls.size - 1).coerceAtLeast(0)))
    }

    companion object {
        private const val EXTRA_URLS = "urls"
        private const val EXTRA_INDEX = "index"

        fun start(ctx: Context, urls: List<String>, index: Int) {
            ctx.startActivity(Intent(ctx, ImageViewerActivity::class.java)
                .putStringArrayListExtra(EXTRA_URLS, ArrayList(urls))
                .putExtra(EXTRA_INDEX, index))
        }
    }
}
