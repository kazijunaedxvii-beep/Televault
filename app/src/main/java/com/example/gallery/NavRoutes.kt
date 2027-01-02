package com.example.gallery

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object PhotosRoute

@Serializable
data object AlbumsRoute

@Serializable
data class AlbumDetailRoute(val albumId: String)

@Serializable
data object VideosRoute

@Serializable
data object FilesRoute

@Serializable
data object BackupDashboardRoute

@Serializable
data object SettingsRoute

@Serializable
data class MediaViewerRoute(
    val internalId: String,
    val scope: String = ViewerScope.PHOTOS.name,
    val albumId: String? = null,
    val folderId: String? = null,
    val sortOption: String? = null,
    val initialPage: Int = 0
)

@Serializable
data class DeviceMediaViewerRoute(
    val uniqueKey: String,
    val bucketName: String? = null
)

@Serializable
data object SearchRoute

@Serializable
data object TransfersRoute

@Serializable
data object PrivateVaultRoute

@Serializable
data object DuplicatesRoute

@Serializable
data object RecycleBinRoute

@Serializable
data object AnalyticsRoute

@Serializable
data object DocumentScannerRoute

@Serializable
data object OfflineManagerRoute

@Serializable
data class MusicPlayerRoute(val openNowPlaying: Boolean = false)

@Serializable
data class CloudCategoryRoute(val categoryName: String)

@Serializable
data object TakeoutImportRoute
