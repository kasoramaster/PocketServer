<?php
$msg = preg_replace('/\r?\n/', "\r\n", stream_get_contents(STDIN));
[$head] = explode("\r\n\r\n", $msg, 2);
$c = json_decode(@file_get_contents(__DIR__ . '/mail.json') ?: '{}', true);
$from = !empty($c['from']) ? $c['from'] : 'pocketserver@localhost';
if (!preg_match('/^From:/mi', $head)) $msg = "From: $from\r\n$msg";
if (!preg_match('/^Date:/mi', $head)) $msg = 'Date: ' . date('r') . "\r\n$msg";
$out = '/storage/emulated/0/pockethtdocs/outbox';
@mkdir($out);
$name = date('Ymd-His-') . bin2hex(random_bytes(3));
file_put_contents("$out/$name.eml", $msg);

$to = [];
preg_match_all('/^(?:To|Cc|Bcc):(.*(?:\r\n[ \t].*)*)/mi', $head, $m);
foreach ($m[1] as $line) {
    preg_match_all('/[\w.+-]+@[\w-]+(\.[\w-]+)+/', $line, $a);
    $to = array_merge($to, $a[0]);
}
$msg = preg_replace('/^Bcc:.*\r\n/mi', '', $msg);

function talk($s, $cmd, $want) {
    if ($cmd !== null) fwrite($s, "$cmd\r\n");
    $r = '';
    while (($l = fgets($s)) !== false) { $r .= $l; if (($l[3] ?? ' ') === ' ') break; }
    if (strpos($r, $want) !== 0) throw new Exception(trim($r) ?: 'No reply from mail server');
    return $r;
}

function deliver($host, $port, $from, $to, $msg, $user, $pass, $verify) {
    $ctx = stream_context_create(['ssl' => ['verify_peer' => $verify, 'verify_peer_name' => $verify, 'peer_name' => $host]]);
    $s = stream_socket_client(($port == 465 ? 'ssl' : 'tcp') . "://$host:$port", $n, $err, 20, STREAM_CLIENT_CONNECT, $ctx);
    if (!$s) throw new Exception("Can't connect to $host:$port $err");
    stream_set_timeout($s, 30);
    talk($s, null, '220');
    $hello = talk($s, 'EHLO pocketserver', '250');
    if ($port != 465 && stripos($hello, 'STARTTLS') !== false) {
        talk($s, 'STARTTLS', '220');
        if (!stream_socket_enable_crypto($s, true, STREAM_CRYPTO_METHOD_TLS_CLIENT)) throw new Exception('TLS failed');
        talk($s, 'EHLO pocketserver', '250');
    } elseif ($user && $port != 465) throw new Exception('Server has no TLS, password not sent');
    if ($user) {
        talk($s, 'AUTH LOGIN', '334');
        talk($s, base64_encode($user), '334');
        talk($s, base64_encode($pass), '235');
    }
    talk($s, "MAIL FROM:<$from>", '250');
    foreach ($to as $t) talk($s, "RCPT TO:<$t>", '25');
    talk($s, 'DATA', '354');
    talk($s, preg_replace('/^\./m', '..', $msg) . "\r\n.", '250');
    fwrite($s, "QUIT\r\n");
}

try {
    if (!$to) throw new Exception('No recipient');
    if (!empty($c['host'])) {
        deliver($c['host'], (int)($c['port'] ?: 587), $from, $to, $msg, $c['user'] ?? '', $c['pass'] ?? '', true);
    } else {
        foreach ($to as $t) {
            $domain = substr(strrchr($t, '@'), 1);
            $dns = json_decode(file_get_contents('https://dns.google/resolve?type=MX&name=' . urlencode($domain)), true);
            $mx = [];
            foreach ($dns['Answer'] ?? [] as $r) if ($r['type'] == 15) { [$p, $h] = explode(' ', $r['data']); $mx[$p] = rtrim($h, '.'); }
            ksort($mx);
            deliver($mx ? reset($mx) : $domain, 25, $from, [$t], $msg, '', '', false);
        }
    }
    file_put_contents("$out/mail.log", "$name sent\n", FILE_APPEND);
} catch (Exception $e) {
    file_put_contents("$out/mail.log", "$name failed: {$e->getMessage()}\n", FILE_APPEND);
    exit(1);
}
