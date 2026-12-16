# Investment Portal

## Run with Compose

From the repository root, export `DEMO_REQUESTER_PASSWORD_HASH`,
`DEMO_APPROVER_PASSWORD_HASH` and `DEMO_SECOND_APPROVER_PASSWORD_HASH` with
`{bcrypt}`-prefixed hashes for your demo passwords. Use single quotes around the
hashes when assigning them in a shell so it preserves each `$`.

Run `docker compose up --build` and open <http://127.0.0.1:8081/>. Sign in with
`requester`, `approver` or `approver2` and the corresponding demo password.
Set `WEB_PORT` to change the portal port. Direct API access is available at
<http://127.0.0.1:8080/> and uses `APP_PORT`. Use HTTPS for network deployments.

## Develop locally

Export the same three account hashes, then start the API on port 8080 with
`docker compose up app` from the repository root.
In `frontend/`, use the Node version from `.nvmrc`, run `npm ci` and then run
`npm start`. Open <http://localhost:4200/>. The development server proxies API
requests to Spring on port 8080. Run `npm test` for the frontend tests and
`npm run build` for a production bundle.
