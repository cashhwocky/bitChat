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

data class ImageEvidence(val text:String,val labels:List<String>,val warning:String="",val pixels:ByteArray?=null,val kind:String="Image") {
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
        val source=android.graphics.ImageDecoder.createSource(context.contentResolver,uri)
        val bitmap=android.graphics.ImageDecoder.decodeBitmap(source){decoder,info,_->
            val scale=minOf(1.0,1024.0/maxOf(info.size.width,info.size.height))
            decoder.setTargetSize((info.size.width*scale).toInt().coerceAtLeast(1),(info.size.height*scale).toInt().coerceAtLeast(1))
            decoder.allocator=android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out=java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,88,out)
        val image=InputImage.fromBitmap(bitmap,0)
        val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val labeler=ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
        var failures=0
        try {
            val text=try {recognizer.process(image).result().text} catch(e:CancellationException){throw e} catch(e:Exception){failures++;""}
            val labels=try {labeler.process(image).result().sortedByDescending{it.confidence}.take(6).map{it.text}} catch(e:CancellationException){throw e} catch(e:Exception){failures++;emptyList()}
            ImageEvidence(text,labels,if(failures>0)"Some image analysis was unavailable." else "",out.toByteArray())
        } finally {recognizer.close();labeler.close();bitmap.recycle()}
    }
}
