package com.noizelabs.pocketserver

import java.io.File

// Nginx and lighttpd can't read .htaccess, so copy its two common uses: front controller and deny all
private fun scan(root: File) = root.walkTopDown().maxDepth(4).filter { it.name == ".htaccess" }.mapNotNull {
    val path = it.parentFile!!.relativeTo(root).invariantSeparatorsPath
    val text = it.readText()
    val deny = ("denied" in text || "Deny from all" in text) && "<Files" !in text
    if (path.matches(Regex("[\\w/-]+")) && (deny || "RewriteRule" in text)) path to deny else null
}.toList()

fun nginxRules(root: File) = "location ~ /\\. { return 404; }\n" + scan(root).joinToString("\n") { (p, deny) ->
    if (deny) "location ^~ /$p/ { return 403; }" else "location /$p/ { try_files \$uri \$uri/ /$p/index.php?\$args; }"
}

fun lighttpdRules(root: File): String {
    val (deny, rewrite) = scan(root).partition { it.second }
    return "url.access-deny = (\".htaccess\")\n" +
        (if (rewrite.isEmpty()) "" else rewrite.joinToString(",", "url.rewrite-if-not-file = (", ")\n") { (p, _) ->
            "\"^/$p/[^?]*(\\?(.*))?$\" => \"/$p/index.php?$2\"" }) +
        deny.joinToString("\n") { (p, _) -> "\$HTTP[\"url\"] =~ \"^/$p/\" { url.access-deny = (\"\") }" }
}
