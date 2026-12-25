package org.myphotosphere.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import java.io.File

// Gestisce il file .nomedia nella cartella delle parziali, che le nasconde dalla galleria.
// Su Android recente un'app normale può crearlo solo tramite una cartella concessa dall'utente.
object NoMedia {

    private const val TAG = "Fotosfera"
    private const val PREFS = "nomedia"
    private const val KEY_TREE = "tree_uri"
    private const val NOMEDIA_NAME = ".nomedia"

    fun partialsDir(): File {
        @Suppress("DEPRECATION")
        val dcim = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        return File(dcim, "MyPhotosphere/Partials")
    }

    // Suggerimento per il selettore di cartelle: parte già dalla cartella giusta.
    fun initialPickerUri(): Uri = DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents",
        "primary:DCIM/MyPhotosphere/Partials"
    )

    // La cartella deve esistere prima che l'utente possa sceglierla.
    fun prepareFolder() {
        try {
            val d = partialsDir()
            if (!d.exists()) d.mkdirs()
        } catch (e: Exception) {
            Log.w(TAG, "Cartella Partials non creata", e)
        }
    }

    private fun savedTree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE, null)?.let { Uri.parse(it) }

    private fun hasNoMedia(context: Context, tree: Uri): Boolean {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(0) == NOMEDIA_NAME) return true
            }
        }
        return false
    }

    // Salva la cartella scelta dall'utente e crea il .nomedia.
    // Restituisce false se la cartella scelta non è quella delle parziali.
    fun saveTree(context: Context, uri: Uri): Boolean {
        val docId = try {
            DocumentsContract.getTreeDocumentId(uri)
        } catch (e: Exception) {
            return false
        }
        if (!docId.trimEnd('/').endsWith("Partials")) return false
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            Log.w(TAG, "Permesso non reso permanente", e)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TREE, uri.toString()).apply()
        ensure(context)
        return true
    }

    // Crea il .nomedia se manca. Restituisce vero solo se alla fine esiste davvero.
    fun ensure(context: Context): Boolean {
        val tree = savedTree(context) ?: return false
        return try {
            if (hasNoMedia(context, tree)) {
                true
            } else {
                val parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree)
                )
                DocumentsContract.createDocument(
                    context.contentResolver, parent, "application/octet-stream", NOMEDIA_NAME
                )
                hasNoMedia(context, tree)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Creazione di .nomedia non riuscita", e)
            false
        }
    }

    // Scrive un file di testo (txt, csv) nella cartella della sessione dentro "Partials".
    // Android non lascia creare file non-foto in DCIM con l'accesso classico: si usa la cartella
    // concessa dall'utente (la stessa del .nomedia). Restituisce false se non è possibile.
    fun writeText(context: Context, sessionName: String, fileName: String, text: String): Boolean {
        val tree = savedTree(context) ?: return false
        return try {
            val resolver = context.contentResolver
            val treeId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, "$treeId/$sessionName")
            // Se il file c'è già (rielaborazione) lo tolgo, per non avere copie "(1)".
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "$treeId/$sessionName")
            val toDelete = ArrayList<Uri>()
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID
                ),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(0) == fileName) {
                        toDelete.add(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1)))
                    }
                }
            }
            for (u in toDelete) DocumentsContract.deleteDocument(resolver, u)
            val ext = fileName.substringAfterLast('.', "")
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
            val doc = DocumentsContract.createDocument(resolver, parent, mime, fileName) ?: return false
            resolver.openOutputStream(doc, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return false
            true
        } catch (e: Exception) {
            Log.w(TAG, "Scrittura di $fileName non riuscita", e)
            false
        }
    }

    // Vero se il .nomedia esiste davvero ora.
    fun isActive(context: Context): Boolean {
        val tree = savedTree(context) ?: return false
        return try {
            hasNoMedia(context, tree)
        } catch (e: Exception) {
            false
        }
    }
}