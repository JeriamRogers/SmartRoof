param([switch]$Renovable, [switch]$VerificarRenovacion)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$config = Get-Content -LiteralPath (Join-Path $project 'app\google-services.json') -Raw | ConvertFrom-Json
$key = $config.client[0].api_key[0].current_key
$projectId = $config.project_info.project_id
$account = Import-Clixml -LiteralPath (Join-Path $env:LOCALAPPDATA 'SmartRoofDemo\dispositivo.xml')
$body = @{
    email = $account.UserName
    password = $account.GetNetworkCredential().Password
    returnSecureToken = $true
} | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Method Post -ContentType 'application/json' -Body $body -Uri "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$key"
} catch {
    throw 'Firebase Authentication no emitió un token. Comprueba la red y la cuenta del dispositivo.'
}
if (!$result.idToken) { throw 'Firebase no devolvió el token temporal.' }
$token = $result.idToken
if ($Renovable -or $VerificarRenovacion) {
    try {
        $form = @{ grant_type='refresh_token'; refresh_token=$result.refreshToken }
        $renewed = Invoke-RestMethod -Method Post -ContentType 'application/x-www-form-urlencoded' -Body $form -Uri "https://securetoken.googleapis.com/v1/token?key=$key"
    } catch {
        throw 'No se pudo renovar la sesión del dispositivo.'
    }
    if (!$renewed.id_token -or !$renewed.refresh_token -or $renewed.user_id -ne $result.localId) {
        throw 'Respuesta de renovación inválida.'
    }
    $token = $renewed.id_token
}
try {
    $command = "https://firestore.us-central1.rep.googleapis.com/v1/projects/$projectId/databases/(default)/documents/roof/command"
    Invoke-RestMethod -Method Get -Uri $command -Headers @{ Authorization = "Bearer $token" } | Out-Null
} catch {
    # Una orden puede no existir todavía en una base recién configurada.
    if ($_.ErrorDetails.Message -notmatch 'Document.*not found') {
        throw 'Firestore no aceptó la identidad del dispositivo. Comprueba la base y su rol.'
    }
}
if ($VerificarRenovacion) {
    Write-Output "Renovación y lectura de Firestore verificadas. Vigencia: $($renewed.expires_in) s."
    return
}
if ($Renovable) {
    $line = "RENOVAR|$key|$($renewed.refresh_token)"
    if ($line.Length -gt 3072) { throw 'La sesión supera el límite serial.' }
    Set-Clipboard -Value $line
    Write-Output 'Sesión renovable copiada. Usar solo en un dispositivo de confianza. Limpiar el portapapeles después.'
    return
}
Set-Clipboard -Value "TOKEN|$token"
Write-Output 'Token temporal validado con Firestore y copiado. Pegar en el monitor serial de Wokwi y darle a Enter.'