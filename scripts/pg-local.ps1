param(
    [Parameter(Mandatory=$true)]
    [ValidateSet("init", "start", "stop", "status")]
    [string]$Action
)

switch ($Action) {
    "init" {
        wsl -u root -e bash -c "pg_ctlcluster 16 main start || service postgresql start"
        wsl -u postgres -e psql -c "ALTER USER postgres WITH PASSWORD 'postgres';"
        wsl -u postgres -e createdb billing_engine 2>$null
        wsl -u postgres -e createdb billing_engine_test 2>$null
        wsl -u root -e pg_lsclusters
    }
    "start" {
        wsl -u root -e bash -c "pg_ctlcluster 16 main start || service postgresql start; pg_lsclusters"
    }
    "stop" {
        wsl -u root -e bash -c "pg_ctlcluster 16 main stop || service postgresql stop"
    }
    "status" {
        wsl -u root -e pg_lsclusters
    }
}
