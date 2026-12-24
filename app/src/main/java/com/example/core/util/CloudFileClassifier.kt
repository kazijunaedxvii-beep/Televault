package com.example.core.util

import com.example.database.CloudFileEntity

enum class CloudFileCategory(val displayLabel: String, val folderName: String) {
    PHOTO("Gallery", "Photos"),
    VIDEO("Videos", "Videos"),
    DOCUMENT("Documents", "Documents"),
    MUSIC("Music", "Music"),
    ARCHIVE("Archives", "Archives"),
    OTHER("Other", "Others")
}

enum class OthersSubfolder(val title: String) {
    DOCUMENTS("Documents"),
    MUSIC("Music")
}

data class OthersSectionPartition(
    val documentFiles: List<CloudFileEntity>,
    val musicFiles: List<CloudFileEntity>,
    val miscOtherFiles: List<CloudFileEntity>
)

object CloudFileClassifier {

    fun classify(file: CloudFileEntity): CloudFileCategory =
        classifyMeta(file.mimeType, file.originalFilename)

    fun classifyMeta(mimeType: String?, fileName: String?): CloudFileCategory = when {
        CloudHiddenFilter.isImageMimeOrExtension(mimeType, fileName) -> CloudFileCategory.PHOTO
        CloudHiddenFilter.isVideoMimeOrExtension(mimeType, fileName) -> CloudFileCategory.VIDEO
        CloudHiddenFilter.isAudioMimeOrExtension(mimeType, fileName) -> CloudFileCategory.MUSIC
        CloudHiddenFilter.isDocumentMimeOrExtension(mimeType, fileName) -> CloudFileCategory.DOCUMENT
        CloudHiddenFilter.isArchiveMimeOrExtension(mimeType, fileName) -> CloudFileCategory.ARCHIVE
        else -> CloudFileCategory.OTHER
    }

    /**
     * Partitions all non-photo/non-video cloud files into dedicated Documents and Music folders
     * inside "Others" plus any remaining miscellaneous files (including archives) below.
     */
    fun partitionOthersSection(allFiles: List<CloudFileEntity>): OthersSectionPartition {
        val cleaned = allFiles
            .filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
            .distinctBy { it.internalId }

        val documents = mutableListOf<CloudFileEntity>()
        val music = mutableListOf<CloudFileEntity>()
        val misc = mutableListOf<CloudFileEntity>()

        for (file in cleaned) {
            when (classify(file)) {
                CloudFileCategory.PHOTO,
                CloudFileCategory.VIDEO -> Unit
                CloudFileCategory.DOCUMENT -> documents += file
                CloudFileCategory.MUSIC -> music += file
                CloudFileCategory.ARCHIVE,
                CloudFileCategory.OTHER -> misc += file
            }
        }

        return OthersSectionPartition(
            documentFiles = documents,
            musicFiles = music,
            miscOtherFiles = misc
        )
    }
}
