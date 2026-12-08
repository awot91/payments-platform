# A guided tour of the ledger. Start it first with: docker compose up --build --wait
# Add -ShowJson to see the full body of every reply.
param([string] $BaseUrl = 'http://localhost:8080/v1', [switch] $ShowJson)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$client = [System.Net.Http.HttpClient]::new()

function Step([string] $Title) {
    Write-Host ''
    Write-Host "== $Title" -ForegroundColor Cyan
}

function Send([string] $Method, [string] $Path, [hashtable] $Body = @{}, [string] $Key = [guid]::NewGuid(), [int] $Expect = 200) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method), "$BaseUrl$Path")
    if ($Method -eq 'POST') {
        $request.Headers.Add('Idempotency-Key', $Key)
        $request.Content = [System.Net.Http.StringContent]::new(($Body | ConvertTo-Json), [Text.Encoding]::UTF8, 'application/json')
    }
    $response = $client.SendAsync($request).GetAwaiter().GetResult()
    $status = [int] $response.StatusCode
    $json = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    $reply = $json | ConvertFrom-Json

    $note = ''
    if ($reply.reason) { $note = " $($reply.reason)" }
    if ($response.Headers.Contains('Idempotent-Replayed') -and $response.Headers.GetValues('Idempotent-Replayed') -contains 'true') {
        $note = ' (replayed: the stored answer, no money moved)'
    }
    Write-Host "$Method $Path -> $status$note"
    if ($ShowJson) { Write-Host $json -ForegroundColor DarkGray }
    if ($status -ne $Expect) { throw "Expected $Expect but got $status" }
    return $reply
}

function Dollars([long] $Cents) { return '$' + ($Cents / 100).ToString('0.00', [Globalization.CultureInfo]::InvariantCulture) }

function ShowBalances {
    $a = (Send GET "/accounts/$($ana.id)").balance
    $b = (Send GET "/accounts/$($ben.id)").balance
    Write-Host "Ana has $(Dollars $a), Ben has $(Dollars $b)" -ForegroundColor Green
}

Step '1. Ana and Ben open accounts'
$ana = Send POST '/accounts' @{ name = 'Ana'; currency = 'USD' } -Expect 201
$ben = Send POST '/accounts' @{ name = 'Ben'; currency = 'USD' } -Expect 201

Step '2. Ana deposits $100.00'
$null = Send POST '/deposits' @{ accountId = $ana.id; amount = 10000; currency = 'USD'; description = 'Payday' } -Expect 201
ShowBalances

Step '3. Ana pays Ben $25.00'
$key = [guid]::NewGuid()
$payment = @{ fromAccountId = $ana.id; toAccountId = $ben.id; amount = 2500; currency = 'USD'; description = 'Dinner' }
$entry = Send POST '/transfers' $payment -Key $key -Expect 201
$entry.postings | Format-Table direction, amount, balanceAfter, accountId | Out-String | Write-Host
ShowBalances

Step '4. The reply got lost, so the client sends exactly the same request again'
$null = Send POST '/transfers' $payment -Key $key -Expect 201
ShowBalances

Step '5. Ana tries to pay Ben $500.00'
$null = Send POST '/transfers' @{ fromAccountId = $ana.id; toAccountId = $ben.id; amount = 50000; currency = 'USD' } -Expect 422
ShowBalances

Step '6. Dinner was cancelled, so the payment is reversed'
$null = Send POST "/entries/$($entry.id)/reversal" -Expect 201
ShowBalances

Step '7. Nothing was erased: Ana''s statement, newest first'
$statement = Send GET "/accounts/$($ana.id)/statement"
$statement.lines | Format-Table type, direction, amount, balanceAfter, description | Out-String | Write-Host

Step '8. Do the books balance?'
$books = Send GET '/trial-balance'
$books.totals | Format-Table | Out-String | Write-Host
Write-Host "Healthy: $($books.healthy)" -ForegroundColor Green
if (-not $books.healthy) { throw 'The books do not balance' }
