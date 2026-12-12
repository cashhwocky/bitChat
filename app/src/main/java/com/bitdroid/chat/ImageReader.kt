package com.bitdroid.chat

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ImageEvidence(val text:String,val labels:List<String>,val warning:String="") {
    fun summary():String=buildString {
        if(text.isNotBlank())append("Recognized text: ").append(text.take(1800)).append('\n')
        if(labels.isNotEmpty())append("Possible objects or scenes: ").append(labels.joinToString(", ")).append('\n')
        if(warning.isNotBlank())append(warning)
        if(isBlank())append("No readable text or confident labels detected.")
    }.trim()
}
object ImageReader {
    private suspend fun <T> Task<T>.result():T=suspendCancellableCoroutine { c ->
        addOnSuccessListener { if(c.isActive)c.resume(it) }
        addOnFailureListener { if(c.isActive)c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
    suspend fun read(context:Context,uri:Uri):ImageEvidence=withContext(Dispatchers.IO) {
        val image=InputImage.fromFilePath(context,uri)
        val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val labeler=ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
        var failures=0
        try {
            val text=try {recognizer.process(image).result().text} catch(e:CancellationException){throw e} catch(e:Exception){failures++;""}
            val labels=try {labeler.process(image).result().sortedByDescending{it.confidence}.take(6).map{it.text}} catch(e:CancellationException){throw e} catch(e:Exception){failures++;emptyList()}
            ImageEvidence(text,labels,if(failures>0)"Some image analysis was unavailable." else "")
        } finally {recognizer.close();labeler.close()}
    }
}
