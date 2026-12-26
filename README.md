# J.A.R.V.I.S.

Node.js backend for the J.A.R.V.I.S. assistant.

## Deploy on Render
1. Create a **Web Service** and connect this repository.
2. Runtime: Node.
3. Build command: `npm install`.
4. Start command: `npm start`.
5. Add `XAI_API_KEY` in Render Environment settings. Never commit the key.
6. Health check path: `/api/health`.

The repository root must also contain the assistant interface as `index.html`.
