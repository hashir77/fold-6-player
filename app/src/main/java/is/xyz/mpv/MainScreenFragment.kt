
package `is`.xyz.mpv

import androidx.documentfile.provider.DocumentFile
import `is`.xyz.mpv.preferences.PreferenceActivity
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.setPadding
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment

class MainScreenFragment : Fragment(R.layout.fragment_main_screen) {

    private lateinit var binding: `is`.xyz.mpv.databinding.FragmentMainScreenBinding
    private lateinit var documentTreeOpener: ActivityResultLauncher<Uri?>

    private var rootUri: Uri? = null
    private val folderStack = mutableListOf<DocumentFile>()
    private var searchQuery = ""

    private val preferences by lazy {
        requireContext().getSharedPreferences("fold6_library", 0)
    }

    private val videoExtensions = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "webm",
        "m4v", "3gp", "ts", "m2ts", "mpg", "mpeg",
        "flv", "ogv", "vob"
    )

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

                    preferences.edit()
                        .putString("general_uri", uri.toString())
                        .apply()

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

        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?, start: Int, count: Int, after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?, start: Int, before: Int, count: Int
            ) {
                searchQuery = s?.toString().orEmpty()
                displayLibrary()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        rootUri = preferences.getString("general_uri", null)?.let(Uri::parse)
        displayLibrary()
    }

    private fun currentFolder(): DocumentFile? {
        return folderStack.lastOrNull()
            ?: rootUri?.let {
                DocumentFile.fromTreeUri(requireContext(), it)
            }
    }

    private fun displayLibrary() {
        if (!isAdded || !::binding.isInitialized) return

        val container = binding.libraryContainer
        container.removeAllViews()

        val folder = currentFolder()

        if (folder == null) {
            binding.itemCount.text = "Select your GENERAL folder"
            addRow("＋  Select GENERAL folder", "Choose your video library") {
                documentTreeOpener.launch(null)
            }
            return
        }

        if (folderStack.isNotEmpty()) {
            addRow("←  Back", "Previous folder") {
                folderStack.removeAt(folderStack.lastIndex)
                displayLibrary()
            }
        }

        binding.itemCount.text = folder.name ?: "GENERAL"

        val files = try {
            folder.listFiles().toList()
        } catch (_: Exception) {
            emptyList()
        }

        val visibleFiles = files
            .filter { file ->
                file.isDirectory || file.name
                    ?.substringAfterLast('.', "")
                    ?.lowercase() in videoExtensions
            }
            .filter { file ->
                searchQuery.isBlank() ||
                    (file.name ?: "").contains(searchQuery, ignoreCase = true)
            }
            .sortedWith(
                compareBy<DocumentFile> { !it.isDirectory }
                    .thenBy { it.name?.lowercase() ?: "" }
            )

        binding.itemCount.text = "${visibleFiles.size} items"

        if (visibleFiles.isEmpty()) {
            addRow(
                if (searchQuery.isNotBlank()) "No matching items" else "Folder is empty",
                "Videos and folders will appear here"
            ) {}
            return
        }

        visibleFiles.forEach { file ->
            val isFolder = file.isDirectory

            addRow(
                (if (isFolder) "▰  " else "▶  ") +
                    (file.name ?: "Unnamed item"),
                if (isFolder) "Folder" else "Video"
            ) {
                if (isFolder) {
                    folderStack.add(file)
                    displayLibrary()
                } else {
                    playFile(file.uri.toString())
                }
            }
        }
    }

    private fun addRow(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ) {
        val context = requireContext()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16)
            setBackgroundColor(android.graphics.Color.rgb(21, 25, 35))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val titleView = TextView(context).apply {
            text = title
            textSize = 14f
            setTextColor(android.graphics.Color.WHITE)
        }

        val subtitleView = TextView(context).apply {
            text = subtitle
            textSize = 11f
            setTextColor(android.graphics.Color.rgb(146, 155, 170))
        }

        row.addView(titleView)
        row.addView(subtitleView)

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = (5 * resources.displayMetrics.density).toInt()
        }

        binding.libraryContainer.addView(row, params)
    }

    private fun playFile(filepath: String) {
        val intent = if (filepath.startsWith("content://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(filepath))
        } else {
            Intent().putExtra("filepath", filepath)
        }

        intent.setClass(requireContext(), MPVActivity::class.java)
        startActivity(intent)
    }
}
