package com.ekoehler.expressivecutout.nexora

import android.content.Context
import android.content.res.Resources
import java.util.Locale

/** Offline translations for the active NEXORA interface. Missing keys retain English. */
internal object NexoraLanguage {
    val tags=listOf("en","nl","de","fr","es","it","pt","tr","pl","id")
    const val SYSTEM="system"
    private const val FILE="nexora_language"
    private const val KEY="choice"
    private var dictionary:Map<String,List<String>>?=null
    private fun prefs(context:Context)=context.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun chosen(context:Context)=prefs(context).getString(KEY,null)?.takeIf{it==SYSTEM || it in tags}
    /** Saved UI state can outlive an app update or a removed language option. */
    fun selection(value:String?):String=value?.takeIf{it==SYSTEM || it in tags} ?: SYSTEM
    fun resolve(choice:String?,systemTag:String):String{
        val language=Locale.forLanguageTag(if(choice==null || choice==SYSTEM)systemTag else choice).language
        return language.takeIf{it in tags} ?: "en"
    }
    fun systemTag()=resolve(SYSTEM,Resources.getSystem().configuration.locales.let{if(it.isEmpty)"en" else it[0].toLanguageTag()})
    fun current(context:Context)=resolve(chosen(context),Resources.getSystem().configuration.locales.let{if(it.isEmpty)"en" else it[0].toLanguageTag()})
    fun select(context:Context,tag:String){require(tag==SYSTEM || tag in tags);prefs(context).edit().putString(KEY,tag).apply();context.getSharedPreferences("nexora",Context.MODE_PRIVATE).edit().putString("language_refresh",tag).apply()}
    fun name(tag:String):String=if(tag==SYSTEM)"System language / Device language" else Locale.forLanguageTag(tag).let{it.getDisplayLanguage(it).replaceFirstChar{c->c.titlecase(it)}}
    @Synchronized private fun table(context:Context):Map<String,List<String>>{
        dictionary?.let{return it}
        val rows=runCatching{context.assets.open("nexora_languages.tsv").bufferedReader(Charsets.UTF_8).useLines{lines->lines.map{it.split('\t')}.filter{it.size==tags.size}.associate{it.first() to it}}}.getOrDefault(emptyMap())
        dictionary=rows
        return rows
    }
    fun text(context:Context,english:String,tag:String=current(context)):String{
        val index=tags.indexOf(tag)
        if(index<=0)return english
        return table(context)[english]?.getOrNull(index)?.takeIf{it.isNotBlank()} ?: english
    }
}
