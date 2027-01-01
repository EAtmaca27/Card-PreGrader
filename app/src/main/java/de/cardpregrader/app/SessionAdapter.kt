package de.cardpregrader.app

import android.content.Context
import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class SessionAdapter(
    context: Context,
    items: List<Session>,
    private val summary: (Session) -> String,
    private val onDelete: (Session) -> Unit,
) : ArrayAdapter<Session>(context, 0, items) {
    private val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.GERMANY)

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val v = convertView ?: LayoutInflater.from(context).inflate(R.layout.row_session, parent, false)
        val s = getItem(position)!!
        v.findViewById<ImageView>(R.id.thumb).setImageBitmap(BitmapFactory.decodeFile(s.thumb.path))
        v.findViewById<TextView>(R.id.label).text = "${dates.format(Date(s.created))}\n${summary(s)}"
        v.findViewById<View>(R.id.delete).setOnClickListener { onDelete(s) }
        return v
    }
}
