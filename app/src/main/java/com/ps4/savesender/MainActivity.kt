package com.ps4.savesender

import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var ipInput: EditText
    private lateinit var portInput: EditText
    private lateinit var userInput: EditText
    private lateinit var logText: TextView
    private lateinit var selectBtn: Button
    private lateinit var sendBtn: Button
    private var selectedUri: Uri? = null

    private val pickZip = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedUri = uri
            sendBtn.isEnabled = true
            log("Archivo ZIP seleccionado listo para enviar.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        ipInput = EditText(this).apply {
            hint = "IP de la PS4 (ej: 192.168.1.50)"
        }
        portInput = EditText(this).apply {
            hint = "Puerto FTP (ej: 2121)"
            setText("2121")
        }
        userInput = EditText(this).apply {
            hint = "ID de Usuario PS4"
            setText("19bf5416")
        }

        selectBtn = Button(this).apply {
            text = "1. Elegir Savegame (.ZIP)"
            setOnClickListener { pickZip.launch("application/zip") }
        }

        sendBtn = Button(this).apply {
            text = "2. Instalar en PS4 por FTP"
            isEnabled = false
            setOnClickListener { startTransfer() }
        }

        logText = TextView(this).apply {
            text = "Activa el servidor FTP en GoldHEN antes de empezar.\n"
            setPadding(0, 32, 0, 0)
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(logText)
        }

        layout.addView(ipInput)
        layout.addView(portInput)
        layout.addView(userInput)
        layout.addView(selectBtn)
        layout.addView(sendBtn)
        layout.addView(scroll)

        setContentView(layout)
    }

    private fun log(msg: String) {
        runOnUiThread { logText.append("\n• $msg") }
    }

    private fun startTransfer() {
        val ip = ipInput.text.toString().trim()
        val port = portInput.text.toString().trim().toIntOrNull() ?: 2121
        val userId = userInput.text.toString().trim()
        val uri = selectedUri ?: return

        if (ip.isEmpty()) {
            log("ERROR: Escribe la IP de tu PS4.")
            return
        }

        sendBtn.isEnabled = false
        selectBtn.isEnabled = false

        thread {
            val tempDir = File(cacheDir, "ps4_extract").apply {
                deleteRecursively()
                mkdirs()
            }

            try {
                log("Descomprimiendo archivo ZIP...")
                contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val outFile = File(tempDir, entry.name)
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                            }
                            entry = zis.nextEntry
                        }
                    }
                }

                log("Conectando a PS4 ($ip:$port)...")
                val ftp = FTPClient()
                ftp.connect(ip, port)
                ftp.login("anonymous", "")
                ftp.enterLocalPassiveMode()
                ftp.setFileType(FTP.BINARY_FILE_TYPE)

                var uploadedCount = 0
                tempDir.walkTopDown().filter { it.isFile && !it.name.endsWith(".json") }.forEach { file ->
                    val parts = file.relativeTo(tempDir).path.split(File.separator)
                    val typeIdx = parts.indexOfFirst { it == "savedata" || it == "savedata_meta" }

                    if (typeIdx != -1 && typeIdx + 1 < parts.size) {
                        val folderType = parts[typeIdx]
                        val cusaFolder = parts[typeIdx + 1]
                        val fileName = parts.last()

                        val remoteDir = "/user/home/$userId/$folderType/$cusaFolder"
                        ftp.makeDirectory("/user/home/$userId/$folderType")
                        ftp.makeDirectory(remoteDir)
                        ftp.changeWorkingDirectory(remoteDir)

                        FileInputStream(file).use { fis ->
                            if (ftp.storeFile(fileName, fis)) {
                                uploadedCount++
                                log("Subido: $folderType/$cusaFolder/$fileName")
                            }
                        }
                    }
                }

                ftp.logout()
                ftp.disconnect()
                log("\n¡LISTO! Se instalaron $uploadedCount archivos correctamente.")
            } catch (e: Exception) {
                log("\nERROR: ${e.message}")
            } finally {
                tempDir.deleteRecursively()
                runOnUiThread {
                    sendBtn.isEnabled = true
                    selectBtn.isEnabled = true
                }
            }
        }
    }
}
