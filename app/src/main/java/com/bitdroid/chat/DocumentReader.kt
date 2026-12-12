package com.bitdroid.chat
import android.content.Context
import android.net.Uri
import android.os.Build
import android.graphics.pdf.PdfRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DocumentReader {
    suspend fun read(c:Context,uri:Uri):ImageEvidence=withContext(Dispatchers.IO) {
        val mime=c.contentResolver.getType(uri).orEmpty()
        when {
            mime.startsWith("image/")->ImageReader.read(c,uri)
            mime=="application/pdf"->{
                require(Build.VERSION.SDK_INT>=35){"PDF extraction requires Android 15 or newer."}
                val fd=c.contentResolver.openFileDescriptor(uri,"r")?:error("Can't open PDF")
                val renderer=try{PdfRenderer(fd)}catch(e:Exception){fd.close();throw e}
                val count=renderer.pageCount;val out=StringBuilder()
                renderer.use{pdf->
                    for(i in 0 until minOf(pdf.pageCount,12)){
                        if(out.length>=12000)break
                        pdf.openPage(i).use{page->
                            out.append("Page ").append(i+1).append(":\n")
                            page.textContents.forEach{part->if(out.length<12000)out.append(part.text.take(12000-out.length)).append('\n')}
                        }
                    }
                }
                ImageEvidence(out.toString(),emptyList(),"PDF preview: up to 12 of "+count+" pages; scanned pages may not contain text.",kind="PDF")
            }
            mime.startsWith("text/")->{
                val text=c.contentResolver.openInputStream(uri)?.bufferedReader()?.use{r->
                    val buf=CharArray(12000);var n=0
                    while(n<buf.size){val k=r.read(buf,n,buf.size-n);if(k<=0)break;n+=k};String(buf,0,n)
                }?:error("Can't open document")
                ImageEvidence(text,emptyList(),"Text preview: first 12,000 characters.",kind="Document")
            }
            else->error("Choose an image, PDF, or plain text document.")
        }
    }
}
