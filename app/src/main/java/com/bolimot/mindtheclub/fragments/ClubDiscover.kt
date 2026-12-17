package com.bolimot.mindtheclub.fragments

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.DiscoverClub
import com.bolimot.mindtheclub.adapters.DiscoverClubsAdapter
import com.bolimot.mindtheclub.functions.debugLine
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.Normalizer

/**
 * Discover, in the Clubs tab: the clubs their creators chose to show (clubDirectory, kept by
 * the Cloud Function syncClubDirectory; the app only reads it).
 *
 *  - No search: the clubs with most members first, in pages of [PAGE], the next page loaded
 *    when the list nears its end.
 *  - Search: the words typed, lowercased and without accents, as the function stores them.
 *    The longest word goes to Firestore (array-contains on keywords, one page of [SEARCH_PAGE]);
 *    the other words filter that page here. Prefixes of the name match ("cyc" finds "Lisbon
 *    cyclists"); words of the description match whole.
 *
 * The rules allow at most 50 documents per query (clubDirectory, request.query.limit).
 */
class ClubDiscover(
    root: View,
    private val scope: LifecycleCoroutineScope,
    private val onOpen: (DiscoverClub) -> Unit
) {
    private val tag = "ClubDiscover"
    private val db = FirebaseFirestore.getInstance()

    private val list: RecyclerView = root.findViewById(R.id.discoverList)
    private val empty: TextView = root.findViewById(R.id.discoverEmpty)
    private val progress: View = root.findViewById(R.id.discoverProgress)
    private val search: EditText = root.findViewById(R.id.discoverSearch)
    private val clear: View = root.findViewById(R.id.discoverSearchClear)
    private val explainer: View = root.findViewById(R.id.discoverExplainer)
    private val adapter = DiscoverClubsAdapter { onOpen(it) }

    /** Clubs on this phone, created or joined: shown as "Joined". */
    private var joined: Set<String> = emptySet()

    private val loaded = mutableListOf<DiscoverClub>()
    private var lastDoc: DocumentSnapshot? = null
    private var endReached = false
    private var loading = false
    private var failed = false
    private var query = ""

    /** Bumped by every new search or reload: answers to an older one are dropped. */
    private var generation = 0
    private var searchJob: Job? = null
    private var everShown = false

    init {
        list.layoutManager = LinearLayoutManager(root.context)
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || query.isNotEmpty()) return
                val lm = recyclerView.layoutManager as LinearLayoutManager
                if (lm.findLastVisibleItemPosition() >= adapter.itemCount - 5) loadPage()
            }
        })

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                explainer.visibility = if (s.isNullOrEmpty()) View.VISIBLE else View.GONE
                scheduleSearch(s?.toString().orEmpty())
            }
        })
        search.setOnEditorActionListener { v, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            val imm = v.context.getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
        clear.setOnClickListener { search.setText("") }
    }

    /** The Discover segment was selected: fresh numbers every time it is opened. */
    fun show() {
        if (!everShown || query.isEmpty()) reload()
        everShown = true
    }

    fun setJoined(ids: Set<String>) {
        joined = ids
        publish()
    }

    private fun scheduleSearch(text: String) {
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(400)
            // Until there is a word of 2 letters, the full list stays.
            val q = text.trim().takeIf { tokensOf(it).isNotEmpty() }.orEmpty()
            if (q == query) return@launch
            query = q
            reload()
        }
    }

    private fun reload() {
        generation++
        loaded.clear()
        lastDoc = null
        endReached = false
        loading = false
        failed = false
        publish()
        if (query.isEmpty()) loadPage() else runSearch()
    }

    private fun loadPage() {
        if (loading || endReached) return
        loading = true
        val gen = generation
        showProgress()
        scope.launch {
            try {
                var q: Query = db.collection("clubDirectory")
                    .orderBy("memberCount", Query.Direction.DESCENDING)
                    .limit(PAGE.toLong())
                lastDoc?.let { q = q.startAfter(it) }
                val snapshot = q.get().await()
                if (gen != generation) return@launch
                loaded += snapshot.documents.mapNotNull { it.toClub() }
                lastDoc = snapshot.documents.lastOrNull() ?: lastDoc
                endReached = snapshot.size() < PAGE
            } catch (e: Exception) {
                if (gen != generation) return@launch
                debugLine(tag, "Discover page failed: ${e.message}")
                failed = true
            } finally {
                if (gen == generation) {
                    loading = false
                    publish()
                }
            }
        }
    }

    private fun runSearch() {
        val tokens = tokensOf(query)
        loading = true
        val gen = generation
        showProgress()
        scope.launch {
            try {
                val first = tokens.maxByOrNull { it.length }!!
                val snapshot = db.collection("clubDirectory")
                    .whereArrayContains("keywords", first)
                    .limit(SEARCH_PAGE.toLong())
                    .get().await()
                if (gen != generation) return@launch
                loaded += snapshot.documents.mapNotNull { it.toClub() }
                    .filter { club -> tokens.all { it in club.keywords } }
                    .sortedByDescending { it.memberCount }
                endReached = true
            } catch (e: Exception) {
                if (gen != generation) return@launch
                debugLine(tag, "Discover search failed: ${e.message}")
                failed = true
            } finally {
                if (gen == generation) {
                    loading = false
                    publish()
                }
            }
        }
    }

    private fun showProgress() {
        if (loaded.isEmpty()) {
            progress.visibility = View.VISIBLE
            empty.visibility = View.GONE
        }
    }

    private fun publish() {
        adapter.submitList(loaded.map { it.copy(joined = it.clubId in joined) })
        progress.visibility = if (loading && loaded.isEmpty()) View.VISIBLE else View.GONE
        val message = when {
            loading || loaded.isNotEmpty() -> null
            failed -> R.string.discover_failed
            query.isNotEmpty() -> R.string.discover_no_results
            lastDoc == null && endReached -> R.string.discover_empty
            else -> null
        }
        empty.visibility = if (message != null) View.VISIBLE else View.GONE
        message?.let { empty.setText(it) }
    }

    private fun DocumentSnapshot.toClub(): DiscoverClub? {
        val name = getString("name")?.takeIf { it.isNotBlank() } ?: return null
        @Suppress("UNCHECKED_CAST")
        val keywords = (get("keywords") as? List<String>).orEmpty()
        return DiscoverClub(
            clubId = id,
            name = name,
            description = getString("description").orEmpty(),
            picture = getString("picture"),
            memberCount = getLong("memberCount")?.toInt() ?: 0,
            keywords = keywords
        )
    }

    companion object {
        private const val PAGE = 25
        private const val SEARCH_PAGE = 50
        private const val PREFIX_MAX = 15

        /**
         * The words of [text] as syncClubDirectory stores them: lowercase, no accents, split on
         * anything that is not a letter or a digit, cut at 15 letters. Words under 2 letters
         * are left out: a single letter would match half the directory.
         */
        fun tokensOf(text: String): List<String> =
            Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .lowercase()
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 2 }
                .map { it.take(PREFIX_MAX) }
                .distinct()
    }
}
