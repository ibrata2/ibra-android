package com.ibraprogram.ibraandroid.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.data.AppRow
import com.ibraprogram.ibraandroid.data.AppStatus
import com.ibraprogram.ibraandroid.install.Phase
import com.ibraprogram.ibraandroid.install.TaskState

data class UiRow(val row: AppRow, val task: TaskState?)

class AppsAdapter(
    private val onOpen: (AppRow) -> Unit,
    private val onAction: (AppRow) -> Unit,
) : ListAdapter<UiRow, AppsAdapter.Holder>(DIFF) {

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val iconBox: View = v.findViewById(R.id.icon_box)
        val name: TextView = v.findViewById(R.id.name)
        val desc: TextView = v.findViewById(R.id.desc)
        val meta: TextView = v.findViewById(R.id.meta)
        val action: MaterialButton = v.findViewById(R.id.action)
        val progress: LinearProgressIndicator = v.findViewById(R.id.progress)
        val status: TextView = v.findViewById(R.id.status)
        var boundRepo: String? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val item = getItem(position)
        val app = item.row.app
        val ctx = h.itemView.context
        val key = app.repo + item.row.status + item.row.installedVersion + app.icon
        if (h.boundRepo != key) {
            UiKit.bindIcon(h.iconBox, app)
            h.boundRepo = key
        }
        h.name.text = app.name
        h.desc.text = app.description.ifBlank { app.about }
        h.desc.visibility = if (h.desc.text.isNullOrBlank()) View.GONE else View.VISIBLE

        val meta = ArrayList<String>()
        if (item.row.status == AppStatus.OTHER && app.isTv) {
            meta += app.category
            if (app.displayVersion.isNotBlank()) meta += "v" + app.displayVersion
        } else if (item.row.status == AppStatus.OTHER) {
            meta += ctx.getString(R.string.platforms_prefix, UiKit.platformNames(ctx, app.platforms))
        } else {
            meta += "v" + app.displayVersion
            UiKit.size(ctx, app.size).takeIf { it.isNotBlank() }?.let { meta += it }
            if (item.row.status == AppStatus.INCOMPATIBLE) {
                meta += ctx.getString(R.string.meta_android_min, UiKit.androidName(app.minSdk))
            }
            if (item.row.status == AppStatus.UPDATE && item.row.installedVersion != null) {
                meta += ctx.getString(R.string.meta_installed, item.row.installedVersion)
            }
        }
        h.meta.text = meta.joinToString("  •  ")

        val task = item.task
        h.action.text = if (item.row.status == AppStatus.OTHER && app.link != null) ctx.getString(R.string.act_open_link)
        else UiKit.actionLabel(ctx, item.row.status, task)
        h.action.isEnabled = item.row.status != AppStatus.INCOMPATIBLE && task?.phase != Phase.INSTALLING
        val tonal = item.row.status == AppStatus.OPEN || item.row.status == AppStatus.OTHER
        UiKit.styleAction(h.action, tonal, item.row.status == AppStatus.INCOMPATIBLE)
        UiKit.bindProgress(h.progress, task)
        val st = UiKit.statusText(ctx, task)
        h.status.text = st
        h.status.visibility = if (st == null) View.GONE else View.VISIBLE
        h.status.setTextColor(ContextCompat.getColor(ctx, if (task?.phase == Phase.FAILED) R.color.ibra_red else R.color.ibra_muted))

        h.itemView.setOnClickListener { onOpen(item.row) }
        h.action.setOnClickListener { onAction(item.row) }
    }

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<UiRow>() {
            override fun areItemsTheSame(a: UiRow, b: UiRow) = a.row.app.repo == b.row.app.repo
            override fun areContentsTheSame(a: UiRow, b: UiRow) = a == b
        }
    }
}
