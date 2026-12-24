package com.example.core.util

import com.example.database.CloudFileEntity

enum class CloudFileCategory {
    PHOTO,
    VIDEO,
    DOCUMENT,
    MUSIC,
    OTHER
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

    fun classify(file: CloudFileEntity): CloudFileCategory = when {
        CloudHiddenFilter.isImageMimeOrExtension(file.mimeType, file.originalFilename) -> CloudFileCategory.PHOTO
        CloudHiddenFilter.isVideoMimeOrExtension(file.mimeType, file.originalFilename) -> CloudFileCategory.VIDEO
        CloudHiddenFilter.isAudioMimeOrExtension(file.mimeType, file.originalFilename) -> CloudFileCategory.MUSIC
        CloudHiddenFilter.isDocumentMimeOrExtension(file.mimeType, file.originalFilename) -> CloudFileCategory.DOCUMENT
        else -> CloudFileCategory.OTHER
    }

    /**
     * Partitions all non-photo/non-video cloud files into dedicated Documents and Music folders
     * inside "Others" plus any remaining miscellaneous files below, preserving uniqueness.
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
