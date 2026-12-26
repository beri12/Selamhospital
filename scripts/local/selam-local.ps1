<#
.SYNOPSIS
  Runs the Selam HMS backend on this computer against your own PostgreSQL server (the one pgAdmin shows).

.DESCRIPTION
  up      creates any missing service databases, starts Kafka and Redis in Docker, starts every service from
          its built jar and waits until each has started. Each service runs its Flyway migrations as it
          starts, so "up" is also how the databases are migrated. Data is kept between runs.
  down    stops the services this script started, and the Kafka and Redis containers (kept, not removed).
  status  shows which services are running.

  Needs: JDK 21, Docker Desktop running, PostgreSQL 14 or newer, and the jars built first:
      cd backend; .\mvnw.cmd -B package -DskipTests

  The PostgreSQL password is read from SELAM_PG_PASSWORD, or asked for. It is never written to disk.
  Logs, process ids and the local signing keys go in .local\ at the repository root, which git ignores.

.EXAMPLE
  .\scripts\local\selam-local.ps1 up
.EXAMPLE
  .\scripts\local\selam-local.ps1 up -PgUser postgres -PgPort 5433
.EXAMPLE
  .\scripts\local\selam-local.ps1 down
#>
param(
    [Parameter(Position = 0)][ValidateSet('up', 'down', 'status')][string]$Action = 'up',
    [string]$PgHost = 'localhost',
    [int]$PgPort = 5432,
    [string]$PgUser = 'postgres',
    # The first administrator, made once when identity first starts on an empty identity_db. The browser
    # tests' set-up signs in with these to build the demo organisation, so keep them unless you change both.
    [string]$OrgCode = 'SELAM',
    [string]$AdminUsername = 'e2eadmin',
    [string]$AdminPassword = 'temporary pass phrase 4821',
    [string]$JavaOptions = '-Xmx512m'
)

$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$State = Join-Path $Root '.local'
$Logs = Join-Path $State 'logs'
$Pids = Join-Path $State 'pids'
$Keys = Join-Path $State 'keys'
$OnWindows = ($PSVersionTable.PSEdition -eq 'Desktop') -or $IsWindows

$Kafka = 'localhost:59092'
$Redis = 56379
$Databases = 'identity_db', 'organization_db', 'patient_db', 'appointment_db', 'clinical_db',
             'laboratory_db', 'radiology_db', 'pharmacy_db', 'billing_db', 'admission_db', 'audit_db'
# Start order: identity first (it signs the tokens), the gateway last.
$Services = 'identity-service', 'organization-service', 'patient-service', 'appointment-service',
            'clinical-service', 'laboratory-service', 'radiology-service', 'pharmacy-service', 'billing-service',
            'admission-service', 'audit-service', 'gateway'

function Jar($name) { Join-Path (Join-Path (Join-Path $Root 'backend') $name) "target/$name-1.0.0-SNAPSHOT.jar" }

function Stop-Services {
    if (-not (Test-Path $Pids)) { return }
    foreach ($f in Get-ChildItem $Pids -Filter '*.pid') {
        $id = [int](Get-Content $f.FullName)
        $p = Get-Process -Id $id -ErrorAction SilentlyContinue
        if ($p) { Stop-Process -Id $id -Force; Write-Host "stopped $($f.BaseName)" }
        Remove-Item $f.FullName
    }
}

function Container($name, [string[]]$runArgs) {
    $running = docker inspect -f '{{.State.Running}}' $name 2>$null
    if ($LASTEXITCODE -ne 0) {
        docker run -d --name $name @runArgs | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "could not start the $name container: is Docker Desktop running?" }
        Write-Host "made and started $name"
    } elseif ($running -ne 'true') {
        docker start $name | Out-Null
        Write-Host "started $name"
    } else {
        Write-Host "$name already running"
    }
}

function Start-Service-Jar($name, [hashtable]$vars) {
    foreach ($k in $vars.Keys) { Set-Item "env:$k" $vars[$k] }
    try {
        $out = Join-Path $Logs "$name.log"
        # Start-Process joins its arguments with spaces and quotes none of them, so a folder path with a
        # space in it would split the jar path in two; it is quoted here.
        $javaArgs = @($JavaOptions.Split(' ', [StringSplitOptions]::RemoveEmptyEntries)) + @('-jar', ('"' + (Jar $name) + '"'))
        $start = @{ FilePath = 'java'; ArgumentList = $javaArgs; PassThru = $true
                    RedirectStandardOutput = $out; RedirectStandardError = (Join-Path $Logs "$name.err.log") }
        if ($OnWindows) { $start.WindowStyle = 'Hidden' }
        $p = Start-Process @start
        Set-Content (Join-Path $Pids "$name.pid") $p.Id
        Write-Host "starting $name (process $($p.Id))"
    } finally {
        foreach ($k in $vars.Keys) { Remove-Item "env:$k" -ErrorAction SilentlyContinue }
    }
}

function Wait-Started {
    $deadline = (Get-Date).AddMinutes(5)
    $waiting = [System.Collections.ArrayList]@($Services)
    while ($waiting.Count -gt 0) {
        foreach ($name in @($waiting)) {
            $log = Join-Path $Logs "$name.log"
            if ((Test-Path $log) -and (Select-String -Path $log -Pattern 'Started \S+Application' -Quiet)) {
                Write-Host "  $name started"; $waiting.Remove($name)
                continue
            }
            $id = [int](Get-Content (Join-Path $Pids "$name.pid"))
            if (-not (Get-Process -Id $id -ErrorAction SilentlyContinue)) {
                Write-Host "  $name stopped while starting. The end of its log:" -ForegroundColor Red
                if (Test-Path $log) { Get-Content $log -Tail 30 }
                throw "$name did not start; its full log is $log. Fix the cause, then run up again (it stops what is left first)."
            }
        }
        if ((Get-Date) -gt $deadline) { throw "still not started after 5 minutes: $($waiting -join ', '); see $Logs" }
        Start-Sleep -Seconds 2
    }
}

function FreeGb {
    # Free space on the drive that holds the repository: the logs and the keys are written there. A full
    # drive shows up later as 500 errors from every service that writes, so it is checked up front.
    $drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot((Resolve-Path $Root).Path))
    [math]::Round($drive.AvailableFreeSpace / 1GB, 2)
}

function Up {
    if ($Root -match '[()&^%!]') {
        Write-Warning "The folder path '$Root' has a character (such as a bracket) that Windows batch files misread, so backend\mvnw.cmd may fail. A path such as C:\dev\Selamhospital avoids it."
    }
    foreach ($s in $Services) {
        if (-not (Test-Path (Jar $s))) { throw "missing $(Jar $s). Build the backend first: cd backend; .\mvnw.cmd -B package -DskipTests" }
    }
    $free = FreeGb
    if ($free -lt 2) {
        throw "only $free GB free on the drive with $Root. PostgreSQL, Kafka and the service logs need room to write; with less than 2 GB the services answer 500. Free some space, then run up again."
    }
    Get-Command java -ErrorAction Stop | Out-Null
    Get-Command docker -ErrorAction Stop | Out-Null

    $password = $env:SELAM_PG_PASSWORD
    if (-not $password) {
        $secure = Read-Host "Password of PostgreSQL user '$PgUser' on ${PgHost}:$PgPort" -AsSecureString
        $password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
    }

    Stop-Services
    New-Item -ItemType Directory -Force -Path $Logs, $Pids, $Keys | Out-Null

    # 1. The databases, through the PostgreSQL JDBC driver the backend build downloaded.
    # The Maven repository is ~/.m2/repository unless MAVEN_OPTS moves it with -Dmaven.repo.local=...
    $m2 = Join-Path (Join-Path $HOME '.m2') 'repository'
    if ($env:MAVEN_OPTS -match '-Dmaven\.repo\.local=("?)([^"\s]+)\1') { $m2 = $Matches[2] }
    $repo = Join-Path $m2 'org/postgresql/postgresql'
    $driver = Get-ChildItem $repo -Recurse -Filter 'postgresql-*.jar' -ErrorAction SilentlyContinue |
              Where-Object { $_.Name -notmatch 'sources|javadoc' } | Sort-Object FullName | Select-Object -Last 1
    if (-not $driver) { throw "no PostgreSQL driver under $repo. Build the backend first: cd backend; .\mvnw.cmd -B package -DskipTests" }
    $jdbc = "jdbc:postgresql://${PgHost}:$PgPort"
    $env:SELAM_PG_PASSWORD = $password
    try {
        java -cp $driver.FullName (Join-Path $PSScriptRoot 'CreateLocalDatabases.java') $jdbc $PgUser @Databases
        if ($LASTEXITCODE -ne 0) { throw "could not reach or prepare PostgreSQL at ${PgHost}:$PgPort as '$PgUser'" }

        # 2. Identity's keys, made once and kept, so tokens and stored MFA secrets survive a restart.
        java (Join-Path $PSScriptRoot 'GenerateLocalKeys.java') $Keys
        if ($LASTEXITCODE -ne 0) { throw 'could not make the local identity keys' }
    } finally {
        Remove-Item env:SELAM_PG_PASSWORD -ErrorAction SilentlyContinue
    }

    # 3. Kafka and Redis.
    Container 'selam-local-kafka' @('-p', '59092:9092',
        '-e', 'KAFKA_NODE_ID=1', '-e', 'KAFKA_PROCESS_ROLES=broker,controller',
        '-e', 'KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://:9093', '-e', "KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://$Kafka",
        '-e', 'KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER', '-e', 'KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093',
        '-e', 'KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT',
        '-e', 'KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1', '-e', 'KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1',
        '-e', 'KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1', 'apache/kafka-native:3.8.0')
    Container 'selam-local-redis' @('-p', "${Redis}:6379", 'redis:7-alpine')

    # 4. The services. Each one migrates its own database with Flyway as it starts.
    $db = { param($name) @{ DB_URL = "$jdbc/$name"; DB_USER = $PgUser; DB_PASSWORD = $password } }
    $common = @{ KAFKA_BOOTSTRAP = $Kafka; JWT_ISSUER = 'http://localhost:8081'
                 JWT_JWK_SET_URI = 'http://localhost:8081/.well-known/jwks.json'; PATIENT_SERVICE_URL = 'http://localhost:8082'
                 # Ten services at Hikari's default of 10 connections would pass PostgreSQL's default
                 # max_connections of 100; five each leaves room for pgAdmin.
                 SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE = '5' }
    function With($a, $b) { $m = @{}; foreach ($h in $a, $b) { foreach ($k in $h.Keys) { $m[$k] = $h[$k] } }; $m }

    Start-Service-Jar 'identity-service' (With (With (& $db 'identity_db') $common) @{
        JWT_SIGNING_KEY_PEM = (Get-Content (Join-Path $Keys 'signing-key.pem') -Raw)
        IDENTITY_DATA_KEY = (Get-Content (Join-Path $Keys 'data-key.txt') -Raw).Trim()
        BOOTSTRAP_ORG_CODE = $OrgCode; BOOTSTRAP_ORG_NAME = 'Selam local'
        BOOTSTRAP_ADMIN_USERNAME = $AdminUsername; BOOTSTRAP_ADMIN_PASSWORD = $AdminPassword })
    Start-Service-Jar 'organization-service' (With $common @{
        ORGANIZATION_DB_URL = "$jdbc/organization_db"; ORGANIZATION_DB_USER = $PgUser; ORGANIZATION_DB_PASSWORD = $password })
    Start-Service-Jar 'patient-service' (With $common @{
        PATIENT_DB_URL = "$jdbc/patient_db"; PATIENT_DB_USER = $PgUser; PATIENT_DB_PASSWORD = $password })
    foreach ($s in 'appointment', 'clinical', 'laboratory', 'radiology', 'pharmacy', 'billing', 'admission', 'audit') {
        Start-Service-Jar "$s-service" (With (& $db "${s}_db") $common)
    }
    Start-Service-Jar 'gateway' (With $common @{ REDIS_HOST = 'localhost'; REDIS_PORT = "$Redis" })

    Write-Host 'waiting for every service to start (the first start migrates the databases, so it is slower)...'
    Wait-Started
    Write-Host ''
    Write-Host "All $($Services.Count) services are up. Gateway: http://localhost:8080   Logs: $Logs" -ForegroundColor Green
    Write-Host "Sign in with organisation $OrgCode. Stop everything with: .\scripts\local\selam-local.ps1 down"
}

switch ($Action) {
    'up' { Up }
    'down' {
        Stop-Services
        foreach ($c in 'selam-local-kafka', 'selam-local-redis') { docker stop $c 2>$null | Out-Null }
        Write-Host 'stopped. Your databases and their data are untouched.'
    }
    'status' {
        foreach ($s in $Services) {
            $f = Join-Path $Pids "$s.pid"
            $alive = (Test-Path $f) -and (Get-Process -Id ([int](Get-Content $f)) -ErrorAction SilentlyContinue)
            $log = Join-Path $Logs "$s.log"
            $mb = if (Test-Path $log) { '{0,8:N1} MB log' -f ((Get-Item $log).Length / 1MB) } else { '' }
            '{0,-22} {1,-12} {2}' -f $s, $(if ($alive) { 'running' } else { 'not running' }), $mb
        }
        $free = FreeGb
        "free on this drive:    $free GB" + $(if ($free -lt 2) { '  (too little: the services will start failing)' } else { '' })
    }
}
