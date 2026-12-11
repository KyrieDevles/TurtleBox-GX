package com.kyriedevles.turtleboxgx.web

import kotlin.js.Promise

/**
 * The browser's own storage (IndexedDB): the card being edited, the card library, layouts and templates the user
 * loaded. Kept on this device only; clearing the site's data clears it.
 */
object Store {
    private val impl: dynamic = js("""(function(){
        var dbp = null;
        function db(){
            if (!dbp) dbp = new Promise(function(res, rej){
                var r = indexedDB.open('turtlebox', 1);
                r.onupgradeneeded = function(){ r.result.createObjectStore('kv'); };
                r.onsuccess = function(){ res(r.result); };
                r.onerror = function(){ rej(r.error); };
            });
            return dbp;
        }
        function tx(mode, f){
            return db().then(function(d){ return new Promise(function(res, rej){
                var t = d.transaction('kv', mode); var q = f(t.objectStore('kv'));
                t.oncomplete = function(){ res(q ? q.result : undefined); };
                t.onerror = function(){ rej(t.error); };
                t.onabort = function(){ rej(t.error); };
            }); });
        }
        return {
            get: function(k){ return tx('readonly', function(s){ return s.get(k); }).then(function(v){ return v === undefined ? null : v; }, function(){ return null; }); },
            put: function(k, v){ return tx('readwrite', function(s){ s.put(v, k); return null; }); },
            del: function(k){ return tx('readwrite', function(s){ s.delete(k); return null; }); },
            keys: function(){ return tx('readonly', function(s){ return s.getAllKeys(); }).then(function(v){ return v || []; }, function(){ return []; }); }
        };
    })()""")

    fun get(key: String): Promise<Any?> = impl.get(key).unsafeCast<Promise<Any?>>()
    fun put(key: String, value: Any?): Promise<Any?> = impl.put(key, value).unsafeCast<Promise<Any?>>()
    fun del(key: String): Promise<Any?> = impl.del(key).unsafeCast<Promise<Any?>>()
    fun keys(): Promise<Array<String>> = impl.keys().unsafeCast<Promise<Array<String>>>()

    fun getBytes(key: String): Promise<ByteArray?> = get(key).then { v: Any? -> if (v == null) null else bytesOf(v.asDynamic()) }
    fun putBytes(key: String, b: ByteArray): Promise<Any?> = put(key, b.toUint8())

    /** A stored Uint8Array / ArrayBuffer as bytes. */
    fun bytesOf(v: dynamic): ByteArray? {
        if (v == null) return null
        return if (js("v instanceof ArrayBuffer") as Boolean) v.unsafeCast<ArrayBuffer>().toBytes() else v.unsafeCast<Uint8Array>().toBytes()
    }
}

/** Small settings (template, zoom...) in localStorage. */
object Prefs {
    fun get(k: String): String? = try { window.localStorage.getItem("tbx.$k") as String? } catch (e: Throwable) { null }
    fun set(k: String, v: String?) {
        try { if (v == null) window.localStorage.removeItem("tbx.$k") else window.localStorage.setItem("tbx.$k", v) } catch (e: Throwable) {}
    }
}
