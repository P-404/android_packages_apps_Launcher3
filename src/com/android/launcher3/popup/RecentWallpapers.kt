/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.popup

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Log
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR

/**
 * Keeps the recent wallpapers of the wallpaper picker at hand for the workspace long press menu,
 * so that it can show them as soon as it opens.
 *
 * They come from the picker's recent wallpapers provider and are reloaded in the background
 * whenever it reports a change or the wallpaper changes.
 */
class RecentWallpapers private constructor(context: Context) {

    /** A recent wallpaper. */
    class Item(
        val id: String,
        val isLive: Boolean,
        val title: String?,
        val placeholderColor: Int,
        val thumbnail: Bitmap,
    )

    private val context = context.applicationContext
    /** Smallest side thumbnails are decoded to, enough for the widest tile of the carousel. */
    private val thumbnailSize =
        (THUMBNAIL_SIZE_DP * this.context.resources.displayMetrics.density).toInt()

    /** The most recent wallpapers, the current one first. Read on the main thread. */
    @Volatile
    var items: List<Item> = emptyList()
        private set

    private val reload = Runnable { reloadNow() }

    init {
        val handler = UI_HELPER_EXECUTOR.handler
        try {
            this.context.contentResolver.registerContentObserver(
                LIST_RECENTS_URI,
                /* notifyForDescendants= */ true,
                object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) = scheduleReload(0)
                },
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Recent wallpapers are unavailable", e)
        }
        WallpaperManager.getInstance(this.context)
            .addOnColorsChangedListener(
                { _: WallpaperColors?, _: Int -> scheduleReload(WALLPAPER_CHANGE_DELAY_MS) },
                handler,
            )
        scheduleReload(0)
    }

    /**
     * Applies the recent wallpaper [item] in the background, then reports whether it worked on
     * the main thread.
     */
    fun apply(item: Item, onDone: (Boolean) -> Unit) {
        UI_HELPER_EXECUTOR.execute {
            val values =
                ContentValues().apply {
                    put(COLUMN_ID, item.id)
                    put(KEY_SET_WALLPAPER_ENTRY_POINT, ENTRY_POINT_LAUNCHER)
                }
            val applied =
                try {
                    context.contentResolver.update(SET_WALLPAPER_URI, values, null) > 0
                } catch (e: Exception) {
                    Log.e(TAG, "Error setting wallpaper ${item.id}", e)
                    false
                }
            MAIN_EXECUTOR.execute { onDone(applied) }
        }
    }

    private fun scheduleReload(delayMs: Long) {
        val handler = UI_HELPER_EXECUTOR.handler
        handler.removeCallbacks(reload)
        handler.postDelayed(reload, delayMs)
    }

    private fun reloadNow() {
        if (context.packageManager.resolveContentProvider(AUTHORITY, 0) == null) {
            items = emptyList()
            return
        }
        val loaded = mutableListOf<Item>()
        try {
            context.contentResolver
                .query(
                    LIST_RECENTS_URI.buildUpon().appendPath(SCREEN_HOME).build(),
                    arrayOf(COLUMN_ID, COLUMN_COMPONENT, COLUMN_TITLE, COLUMN_PLACEHOLDER_COLOR),
                    null,
                    null,
                )
                ?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(COLUMN_ID)
                    val componentIndex = cursor.getColumnIndex(COLUMN_COMPONENT)
                    val titleIndex = cursor.getColumnIndex(COLUMN_TITLE)
                    val colorIndex = cursor.getColumnIndex(COLUMN_PLACEHOLDER_COLOR)
                    while (cursor.moveToNext() && loaded.size < MAX_ITEMS) {
                        val id = cursor.getString(idIndex) ?: continue
                        val thumbnail = loadThumbnail(id) ?: continue
                        loaded +=
                            Item(
                                id = id,
                                isLive =
                                    componentIndex >= 0 && !cursor.isNull(componentIndex),
                                title =
                                    if (titleIndex >= 0) {
                                        cursor.getString(titleIndex)?.ifEmpty { null }
                                    } else {
                                        null
                                    },
                                placeholderColor =
                                    if (colorIndex >= 0) cursor.getInt(colorIndex)
                                    else Color.TRANSPARENT,
                                thumbnail = thumbnail,
                            )
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load recent wallpapers", e)
        }
        items = loaded
    }

    private fun loadThumbnail(id: String): Bitmap? {
        val uri =
            BASE_URI.buildUpon()
                .appendPath(PATH_THUMB)
                .appendPath(id)
                .appendQueryParameter(KEY_DESTINATION, SCREEN_HOME)
                .build()
        return try {
            val bytes =
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= thumbnailSize) {
                sampleSize *= 2
            }
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            )
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load the thumbnail of $id", e)
            null
        }
    }

    companion object {
        private const val TAG = "RecentWallpapers"

        /** Wallpapers shown in the long press menu, the current one included. */
        const val MAX_ITEMS = 4

        private const val THUMBNAIL_SIZE_DP = 140

        // Contract of the wallpaper picker's RecentWallpapersProvider.
        private const val AUTHORITY = "com.android.wallpaper.recents"
        private const val PATH_LIST_RECENTS = "list_recent"
        private const val PATH_THUMB = "thumb"
        private const val PATH_SET_WALLPAPER = "set_recent_wallpaper"
        private const val COLUMN_ID = "id"
        private const val COLUMN_COMPONENT = "component"
        private const val COLUMN_TITLE = "title"
        private const val COLUMN_PLACEHOLDER_COLOR = "placeholder_color"
        private const val KEY_DESTINATION = "destination"
        private const val KEY_SET_WALLPAPER_ENTRY_POINT = "set_wallpaper_entry_point"
        private const val SCREEN_HOME = "home_screen"
        /** Entry point Pixel Launcher reports when applying a wallpaper from this menu. */
        private const val ENTRY_POINT_LAUNCHER = 3

        private val BASE_URI: Uri =
            Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(AUTHORITY).build()
        private val LIST_RECENTS_URI: Uri =
            BASE_URI.buildUpon().appendPath(PATH_LIST_RECENTS).build()
        private val SET_WALLPAPER_URI: Uri =
            BASE_URI.buildUpon().appendPath(PATH_SET_WALLPAPER).build()

        /** Lets the picker record the new wallpaper before reading the list again. */
        private const val WALLPAPER_CHANGE_DELAY_MS = 500L

        @Volatile private var instance: RecentWallpapers? = null

        @JvmStatic
        fun get(context: Context): RecentWallpapers =
            instance
                ?: synchronized(this) {
                    instance ?: RecentWallpapers(context).also { instance = it }
                }
    }
}
