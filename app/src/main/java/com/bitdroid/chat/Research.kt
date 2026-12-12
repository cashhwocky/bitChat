package com.bitdroid.chat
import android.net.Uri
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.net.HttpURLConnection
import java.net.URL

data class Source(val title:String,val url:String,val extract:String)
object Research {
    private const val agent="bitChat/1.1 (https://github.com/cashhwocky/bitChat)"
    private fun fetch(url:String):JSONObject {
        val c=URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout=10000;c.readTimeout=12000
            c.setRequestProperty("User-Agent",agent)
            c.setRequestProperty("Accept","application/json")
            check(c.responseCode==200){"Reference server HTTP "+c.responseCode}
            return JSONObject(c.inputStream.bufferedReader().use{r->
                val out=StringBuilder();val buf=CharArray(4096)
                while(true){val n=r.read(buf);if(n<0)break;out.append(buf,0,n);check(out.length<300000){"Response too large"}}
                out.toString()
            })
        }finally{c.disconnect()}
    }
    fun topic(q:String)=q.trim().take(240).replace(Regex("(?i)^(?:who is|what is|what's|tell me about|look up|research|search for)\\s+(?:the\\s+)?(?:rapper\\s+|artist\\s+|singer\\s+)?"),"").substringBefore('?').substringBefore(". ").trim()
    suspend fun search(q:String):List<Source> = withContext(Dispatchers.IO){
        val term=topic(q)
        require(term.isNotBlank()){"Enter a research topic."}
        val sources=mutableListOf<Source>();var completed=0
        try {
            val url="https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch="+Uri.encode(term)+"&gsrlimit=3&gsrnamespace=0&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exchars=850&format=json&formatversion=2"
            val pages=fetch(url).optJSONObject("query")?.optJSONArray("pages")
            if(pages!=null)for(i in 0 until pages.length()){
                val p=pages.getJSONObject(i);val title=p.optString("title");val extract=p.optString("extract");val link=p.optString("fullurl")
                if(title.isNotBlank()&&extract.isNotBlank()&&link.startsWith("https://en.wikipedia.org/"))sources.add(Source(title,link,extract.take(850)))
            }
            completed++
        }catch(e:CancellationException){throw e}catch(_:Exception){}
        if(Regex("(?i)\\b(rapper|artist|singer|band|musician|music)\\b").containsMatchIn(q)){
            try{
                val artists=fetch("https://musicbrainz.org/ws/2/artist/?query="+Uri.encode("artist:\""+term.replace("\"","")+"\"")+"&limit=3&fmt=json").optJSONArray("artists")
                if(artists!=null)for(i in 0 until artists.length()){
                    val p=artists.getJSONObject(i);val name=p.optString("name");val id=p.optString("id")
                    if(name.isBlank()||!id.matches(Regex("[0-9a-f-]{36}"))||p.optInt("score")<90)continue
                    val text=buildString{
                        append("MusicBrainz artist record: ").append(name)
                        p.optString("disambiguation").takeIf{it.isNotBlank()}?.let{append(". ").append(it)}
                        p.optString("type").takeIf{it.isNotBlank()}?.let{append(". Type: ").append(it)}
                        p.optString("country").takeIf{it.isNotBlank()}?.let{append(". Country: ").append(it)}
                    }
                    sources.add(Source(name,"https://musicbrainz.org/artist/"+id,text))
                }
                completed++
            }catch(e:CancellationException){throw e}catch(_:Exception){}
        }
        check(completed>0){"Reference services unavailable. Try again later."}
        sources.take(4)
    }
    fun answer(sources:List<Source>):String {
        if(sources.isEmpty())return "I couldn't find a useful reference for that topic. I don't have enough evidence to answer reliably."
        return "Here are the reference matches. They may not fully answer your question. These records alone cannot establish why someone's popularity changed.\n\n"+
            sources.mapIndexed{i,s->"["+(i+1)+"] "+s.title+"\n"+s.extract}.joinToString("\n\n")
    }
}
