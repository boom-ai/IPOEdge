package com.boomai.ipoedge.data.allotment

/**
 * Builds the JavaScript injected into the registrar's page inside the in-app WebView.
 * It selects the IPO in the dropdown and fills the PAN; it NEVER touches the captcha field, and
 * never submits: the user types the captcha and presses the site's own button.
 *
 * Works for React/Angular pages too (native value setter + input/change events) and retries for
 * ~20 s because many of these pages populate their dropdown asynchronously.
 */
internal object PrefillJs {

    data class Spec(
        /** CSS selectors tried in order for the company dropdown. */
        val selectSelectors: List<String> = listOf("select"),
        /** CSS selectors tried in order for the PAN input. */
        val panSelectors: List<String> = emptyList(),
        /** Optional radios/buttons to click first so the PAN input is visible ("search by PAN"). */
        val panModeSelectors: List<String> = emptyList(),
        /** Optional <select> that chooses the search type, with the option text/value to pick. */
        val modeSelectSelector: String? = null,
        val modeOptionHint: String? = null
    )

    fun build(spec: Spec, issue: RegistrarIssue, pan: String): String {
        val j = { s: String -> jsString(s) }
        return """
(function(){
  var ISSUE_ID=${j(issue.issueId)}, ISSUE_NAME=${j(issue.issueName)}, PAN=${j(pan)};
  var SEL=${jsArray(spec.selectSelectors)}, PANSEL=${jsArray(spec.panSelectors)}, MODESEL=${jsArray(spec.panModeSelectors)};
  var MODESELECT=${spec.modeSelectSelector?.let(j) ?: "null"}, MODEHINT=${spec.modeOptionHint?.let(j) ?: "null"};
  function norm(s){return String(s||'').toLowerCase().replace(/&/g,' ').replace(/\b(limited|ltd|ipo|sme)\b/g,' ').replace(/[^a-z0-9]+/g,' ').trim();}
  function setNative(el,v){
    var proto=el.tagName==='SELECT'?HTMLSelectElement.prototype:HTMLInputElement.prototype;
    var d=Object.getOwnPropertyDescriptor(proto,'value'); if(d&&d.set){d.set.call(el,v);}else{el.value=v;}
    ['input','change','blur'].forEach(function(t){el.dispatchEvent(new Event(t,{bubbles:true}));});
  }
  function first(list){for(var i=0;i<list.length;i++){var e=document.querySelector(list[i]); if(e) return e;} return null;}
  function pickOption(sel){
    var want=norm(ISSUE_NAME), best=null, opts=sel.options;
    for(var i=0;i<opts.length;i++){var o=opts[i];
      if(ISSUE_ID && o.value===ISSUE_ID){best=o;break;}
      var n=norm(o.text); if(n && n===want){best=o;break;}
      if(!best && n && want && (n.indexOf(want)===0||want.indexOf(n)===0)){best=o;}
    }
    return best;
  }
  var doneSel=false, donePan=false, doneMode=!MODEHINT, tries=0;
  var timer=setInterval(function(){
    tries++;
    try{
      var m=first(MODESEL); if(m && !m.__ipoedge){m.__ipoedge=1; m.click();}
      if(!doneMode){var ms=document.querySelector(MODESELECT);
        if(ms&&ms.options&&ms.options.length>1){for(var k=0;k<ms.options.length;k++){var ot=(ms.options[k].text+' '+ms.options[k].value).toLowerCase();
          if(ot.indexOf(MODEHINT.toLowerCase())>=0){setNative(ms,ms.options[k].value);doneMode=true;break;}}}}
      if(!doneSel){var s=first(SEL);
        if(!s){var all=document.querySelectorAll('select');for(var a=0;a<all.length&&!s;a++){if(all[a].options.length>3&&pickOption(all[a])){s=all[a];}}}
        if(s&&s.options&&s.options.length>1){var o=pickOption(s); if(o){setNative(s,o.value);doneSel=true;}}}
      if(!donePan){var p=first(PANSEL);
        if(!p){var ins=document.querySelectorAll('input[type=text],input:not([type])');
          for(var q=0;q<ins.length&&!p;q++){var h=(ins[q].id+' '+ins[q].name+' '+ins[q].placeholder).toLowerCase(); if(/pan/.test(h)&&ins[q].offsetParent!==null){p=ins[q];}}}
        if(p&&p.offsetParent!==null){p.focus();setNative(p,PAN);donePan=true;}}
    }catch(e){}
    if((doneSel&&donePan&&doneMode)||tries>50){clearInterval(timer);}
  },400);
})();
""".trimIndent()
    }

    /** JS string literal safe for embedding in a <script> / evaluateJavascript. */
    fun jsString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '<' -> sb.append("\\u003c")
                ' ' -> sb.append("\\u2028")
                ' ' -> sb.append("\\u2029")
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    fun jsArray(items: List<String>): String = items.joinToString(",", "[", "]") { jsString(it) }
}
