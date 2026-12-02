package app.quandian.data.model

data class ImportConflict(val fileName: String, val existingName: String, val markCount: Int)

enum class ImportChoice { KEEP_COPY, NEW_REVISION, CANCEL }
