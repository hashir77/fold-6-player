
package `is`.xyz.mpv

import `is`.xyz.mpv.preferences.PreferenceActivity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment
import androidx.core.view.setPadding
import java.util.concurrent.Executors

class MainScreenFragment : Fragment(R.layout.fragment_main_screen) {

    private lateinit var binding: `is`.xyz.mpv.databinding.FragmentMainScreenBinding
    private lateinit var documentTreeOpener: ActivityResultLauncher<Uri?>

    private var rootUri: Uri? = null
    private val folderStack = mutableListOf<DocumentFile>()
    private var searchQuery = ""

    private var currentFilter = Filter.ALL
    private var currentSort = Sort.NAME
    private var gridMode = true
    private var renderGeneration = 0

    private val preferences by lazy {
        requireContext().getSharedPreferences("fold6_library", 0)
    }

    private val videoExtensions = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "webm",
        "m4v", "3gp", "ts", "m2ts", "mpg", "mpeg",
        "flv", "ogv", "vob"
    )

    private enum class Filter(val label: String) {
        ALL("All"),
        VIDEOS("Videos"),
        FOLDERS("Folders"),
        RECENT("Recent"),
        FAVOURITES("Favourites")
    }

    private enum class Sort(val label: String) {
        NAME("Name"),
        NEWEST("Recently modified"),
        OLDEST("Oldest first"),
        SIZE("Largest first")
    }

    companion object {
        private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        documentTreeOpener =
            registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) {
                    try {
                        requireContext().contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {
                    }

                    rootUri = uri
                    folderStack.clear()

                    if (preferences.getBoolean("remember_library", true)) {
                        preferences.edit()
                            .putString("general_uri", uri.toString())
                            .apply()
                    }

                    displayLibrary()
                }
            }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding =
            `is`.xyz.mpv.databinding.FragmentMainScreenBinding.bind(view)

        Utils.handleInsetsAsPadding(binding.root)

        binding.docBtn.text = "GENERAL"

        binding.docBtn.setOnClickListener {
            documentTreeOpener.launch(rootUri)
        }

        binding.filepickerBtn.setOnClickListener {
            documentTreeOpener.launch(rootUri)
        }

        binding.settingsBtn.setOnClickListener {
            startActivity(Intent(requireContext(), PreferenceActivity::class.java))
        }

        binding.urlBtn.setOnClickListener {
            val helper = Utils.OpenUrlDialog(requireContext())
            with(helper) {
                builder.setPositiveButton(R.string.dialog_ok) { _, _ ->
                    playFile(helper.text)
                }
                builder.setNegativeButton(R.string.dialog_cancel) { dialog, _ ->
                    dialog.cancel()
                }
                create().show()
            }
        }

        binding.switch1.isChecked =
            preferences.getBoolean("remember_library", true)

        binding.switch1.setOnCheckedChangeListener { _, checked ->
            preferences.edit()
                .putBoolean("remember_library", checked)
                .apply()

            if (!checked) {
                preferences.edit().remove("general_uri").apply()
            } else {
                rootUri?.let {
                    preferences.edit()
                        .putString("general_uri", it.toString())
                        .apply()
                }
            }
        }

        binding.searchInput.addTextChangedListener(object :
            android.text.TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?, start: Int, count: Int, after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?, start: Int, before: Int, count: Int
            ) {
                searchQuery = s?.toString().orEmpty()
                displayLibrary()
            }

            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        binding.filterBtn.setOnClickListener {
            val filters = Filter.values()
            currentFilter = filters[(filters.indexOf(currentFilter) + 1) % filters.size]
            binding.filterBtn.text = currentFilter.label
            displayLibrary()
        }

        binding.sortBtn.setOnClickListener {
            showSortDialog()
        }

        binding.viewBtn.setOnClickListener {
            gridMode = !gridMode
            binding.viewBtn.text = if (gridMode) "List" else "Grid"
            displayLibrary()
        }

        rootUri = preferences.getString("general_uri", null)?.let(Uri::parse)
        displayLibrary()
    }

    private fun currentFolder(): DocumentFile? {
        return folderStack.lastOrNull()
            ?: rootUri?.let {
                DocumentFile.fromTreeUri(requireContext(), it)
            }
    }

    private fun showSortDialog() {
        val options = Sort.values().map { it.label }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("Sort library")
            .setSingleChoiceItems(options, Sort.values().indexOf(currentSort)) { dialog, which ->
                currentSort = Sort.values()[which]
                dialog.dismiss()
                displayLibrary()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun displayLibrary() {
        if (!isAdded || !::binding.isInitialized) return

        val generation = ++renderGeneration
        val container = binding.libraryContainer
        container.removeAllViews()

        val folder = currentFolder()

        if (folder == null) {
            binding.itemCount.text = "Select your GENERAL folder"
            addMessage(
                "＋",
                "Choose your video library",
                "Select the folder containing your videos and series."
            ) {
                documentTreeOpener.launch(null)
            }
            return
        }

        if (folderStack.isNotEmpty()) {
            addMessage("←", "Back to previous folder", "Return to the parent folder") {
                folderStack.removeAt(folderStack.lastIndex)
                displayLibrary()
            }
        }

        val files = try {
            folder.listFiles().toList()
        } catch (_: Exception) {
            emptyList()
        }

        var visibleFiles = files.filter { file ->
            file.isDirectory || isVideo(file)
        }

        visibleFiles = visibleFiles.filter { file ->
            searchQuery.isBlank() ||
                (file.name ?: "").contains(searchQuery, ignoreCase = true)
        }

        visibleFiles = when (currentFilter) {
            Filter.ALL -> visibleFiles
            Filter.VIDEOS -> visibleFiles.filter { !it.isDirectory }
            Filter.FOLDERS -> visibleFiles.filter { it.isDirectory }
            Filter.RECENT -> visibleFiles.filter {
                !it.isDirectory && isRecent(it)
            }
            Filter.FAVOURITES -> visibleFiles.filter {
                !it.isDirectory && isFavourite(it)
            }
        }

        visibleFiles = when (currentSort) {
            Sort.NAME -> visibleFiles.sortedWith(
                compareBy<DocumentFile> { !it.isDirectory }
                    .thenBy { it.name?.lowercase() ?: "" }
            )
            Sort.NEWEST -> visibleFiles.sortedByDescending { it.lastModified() }
            Sort.OLDEST -> visibleFiles.sortedBy { it.lastModified() }
            Sort.SIZE -> visibleFiles.sortedByDescending { it.length() }
        }

        val folderName = folder.name ?: "GENERAL"
        binding.itemCount.text =
            "$folderName  ·  ${visibleFiles.size} items"

        if (visibleFiles.isEmpty()) {
            val message = when (currentFilter) {
                Filter.RECENT -> "No recently opened videos"
                Filter.FAVOURITES -> "No favourites yet"
                else -> if (searchQuery.isNotBlank()) {
                    "No matching items"
                } else {
                    "This folder is empty"
                }
            }

            addMessage("◌", message, "Your videos and folders will appear here.")
            return
        }

        val screenWidth = resources.configuration.screenWidthDp
        val columns = if (!gridMode) 1 else when {
            screenWidth >= 900 -> 5
            screenWidth >= 650 -> 4
            screenWidth >= 430 -> 3
            else -> 2
        }

        container.columnCount = columns

        visibleFiles.forEach { file ->
            if (generation != renderGeneration) return

            addMediaItem(file, columns, generation)
        }
    }

    private fun isVideo(file: DocumentFile): Boolean {
        val extension = file.name
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?: return false

        return extension in videoExtensions
    }

    private fun addMediaItem(
        file: DocumentFile,
        columns: Int,
        generation: Int
    ) {
        val context = requireContext()
        val isFolder = file.isDirectory
        val name = file.name ?: "Unnamed item"
        val favourite = !isFolder && isFavourite(file)

        val card = LinearLayout(context).apply {
            orientation = if (gridMode) {
                LinearLayout.VERTICAL
            } else {
                LinearLayout.HORIZONTAL
            }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (if (gridMode) 7 else 10).dp(),
                8.dp(),
                (if (gridMode) 7 else 10).dp(),
                8.dp()
            )
            background = roundedBackground(
                Color.rgb(19, 23, 32),
                14.dp()
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (isFolder) {
                    folderStack.add(file)
                    displayLibrary()
                } else {
                    addRecent(file)
                    playFile(file.uri.toString())
                }
            }
            setOnLongClickListener {
                if (!isFolder) {
                    toggleFavourite(file)
                    displayLibrary()
                    true
                } else {
                    false
                }
            }
        }

        val artwork = FrameLayout(context).apply {
            background = roundedBackground(
                Color.rgb(29, 35, 48),
                10.dp()
            )
        }

        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            tag = file.uri.toString()
            contentDescription = name
        }

        val imageSize = if (gridMode) 142.dp() else 64.dp()

        artwork.addView(
            image,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val symbol = TextView(context).apply {
            text = if (isFolder) "▰" else "▶"
            textSize = if (gridMode) 31f else 23f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(155, 184, 255))
        }

        artwork.addView(
            symbol,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        if (!isFolder) {
            loadThumbnail(file, image, generation)
        }

        if (gridMode) {
            card.addView(
                artwork,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    imageSize
                )
            )
        } else {
            card.addView(
                artwork,
                LinearLayout.LayoutParams(imageSize, imageSize)
            )
        }

        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                if (gridMode) 2.dp() else 11.dp(),
                if (gridMode) 8.dp() else 0,
                2.dp(),
                0
            )
        }

        val title = TextView(context).apply {
            text = name
            textSize = if (gridMode) 12.5f else 14f
            maxLines = if (gridMode) 3 else 2
            ellipsize = null
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val subtitle = TextView(context).apply {
            text = when {
                isFolder -> "Folder"
                favourite -> "★ Favourite  ·  ${formatSize(file.length())}"
                else -> formatSize(file.length())
            }
            textSize = 10.5f
            setTextColor(Color.rgb(146, 155, 170))
            setPadding(0, 4.dp(), 0, 0)
        }

        details.addView(title)
        details.addView(subtitle)

        if (gridMode) {
            card.addView(
                details,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            card.addView(
                details,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
        }

        val params = GridLayout.LayoutParams(
            GridLayout.spec(GridLayout.UNDEFINED, 1f),
            GridLayout.spec(GridLayout.UNDEFINED, 1f)
        ).apply {
            width = 0
            height = GridLayout.LayoutParams.WRAP_CONTENT
            setMargins(4.dp(), 4.dp(), 4.dp(), 4.dp())
        }

        binding.libraryContainer.addView(card, params)
    }

    private fun loadThumbnail(
        file: DocumentFile,
        image: ImageView,
        generation: Int
    ) {
        if (Build.VERSION.SDK_INT < 29) return

        val uri = file.uri
        val expectedTag = uri.toString()

        thumbnailExecutor.execute {
            val bitmap = try {
                requireContext().contentResolver.loadThumbnail(
                    uri,
                    Size(360, 240),
                    null
                )
            } catch (_: Exception) {
                null
            }

            if (bitmap != null) {
                activity?.runOnUiThread {
                    if (
                        isAdded &&
                        generation <= renderGeneration &&
                        image.tag == expectedTag
                    ) {
                        image.setImageBitmap(bitmap)
                    }
                }
            }
        }
    }

    private fun addMessage(
        symbol: String,
        title: String,
        description: String,
        onClick: (() -> Unit)? = null
    ) {
        val context = requireContext()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(18.dp())
            background = roundedBackground(
                Color.rgb(19, 23, 32),
                14.dp()
            )
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }

        val icon = TextView(context).apply {
            text = symbol
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(155, 184, 255))
        }

        val heading = TextView(context).apply {
            text = title
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 8.dp(), 0, 4.dp())
        }

        val detail = TextView(context).apply {
            text = description
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(146, 155, 170))
        }

        card.addView(icon)
        card.addView(heading)
        card.addView(detail)

        val params = GridLayout.LayoutParams(
            GridLayout.spec(GridLayout.UNDEFINED, 1f),
            GridLayout.spec(GridLayout.UNDEFINED, 1f)
        ).apply {
            width = 0
            height = GridLayout.LayoutParams.WRAP_CONTENT
            setMargins(4.dp(), 6.dp(), 4.dp(), 6.dp())
        }

        binding.libraryContainer.addView(card, params)
    }

    private fun addRecent(file: DocumentFile) {
        val recent = preferences.getStringSet("recent_videos", emptySet())
            ?.toMutableList()
            ?: mutableListOf()

        recent.remove(file.uri.toString())
        recent.add(0, file.uri.toString())

        preferences.edit()
            .putStringSet("recent_videos", recent.take(100).toSet())
            .apply()
    }

    private fun isRecent(file: DocumentFile): Boolean {
        return preferences.getStringSet("recent_videos", emptySet())
            ?.contains(file.uri.toString()) == true
    }

    private fun isFavourite(file: DocumentFile): Boolean {
        return preferences.getStringSet("favourite_videos", emptySet())
            ?.contains(file.uri.toString()) == true
    }

    private fun toggleFavourite(file: DocumentFile) {
        val favourites = preferences
            .getStringSet("favourite_videos", emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()

        val uri = file.uri.toString()

        if (!favourites.add(uri)) {
            favourites.remove(uri)
        }

        preferences.edit()
            .putStringSet("favourite_videos", favourites)
            .apply()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "Video"

        val mb = bytes / (1024.0 * 1024.0)

        return if (mb >= 1024) {
            String.format("%.1f GB", mb / 1024)
        } else {
            String.format("%.0f MB", mb)
        }
    }

    private fun roundedBackground(color: Int, radius: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            setStroke(
                1.dp(),
                Color.rgb(39, 46, 61)
            )
        }
    }

    private fun Int.dp(): Int {
        return (this * resources.displayMetrics.density).toInt()
    }

    private fun playFile(filepath: String) {
        val intent = if (filepath.startsWith("content://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(filepath))
        } else {
            Intent().putExtra("filepath", filepath)
        }

        intent.setClassName(requireContext(), "is.xyz.mpv.MPVActivity")
        startActivity(intent)
    }
}
