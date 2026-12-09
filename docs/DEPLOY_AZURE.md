# Hosting 404 Food Not Found on Azure (App Service, B1)

One Azure Web App runs the backend **and** serves the website, so the whole app has one address:
`https://<your-app-name>.azurewebsites.net`. Paid from the Azure for Students credit (B1 plan).

What is where on Azure (all under `/home`, which Azure keeps when the app restarts or is redeployed):

| On Azure | What | From |
|---|---|---|
| `/home/site/wwwroot/app.jar` | the program (backend + web pages) | `deploy/app.jar` (or `backend/target/*.jar`) |
| `/home/site/data/` | restaurants, timetables, road warnings; users, rides and chats are created here | `deploy/azure-data.zip` |
| `/home/site/config.txt` | your keys (AI, Google, TomTom, email, admins) | your `backend/config.txt` |

The site starts empty: no users, rides or chats. Anyone with the link can sign up; sign-up sends real
verification emails through the email settings in `config.txt`.

## 0. Build (only after changing code)

`deploy/app.jar` is already built from the current code. After any code change, rebuild it:

```powershell
cd backend
mvn -DskipTests package
copy target\food-not-found-backend-0.1.0-SNAPSHOT.jar ..\deploy\app.jar
```

## 1. Create the Web App (VS Code, Azure App Service extension)

1. VS Code: click the **Azure** icon on the left, **Sign in to Azure** with your student account.
2. Under **App Service**, click **+** (or right-click your subscription) → **Create New Web App... (Advanced)**.
3. Answer:
   - Name: e.g. `food404-um` (it becomes `https://food404-um.azurewebsites.net`)
   - Resource group: **Create new**, e.g. `food404` (if a first try already made it, choose the existing `food404`)
   - Runtime stack: **Java 17**
   - Java web server stack: **Java SE (Embedded Web Server)**
   - Operating system: **Linux**
   - Location: **Malaysia West**. Azure for Students only allows a few regions (this subscription: Malaysia West,
     East Asia, Korea Central, India South Central, UAE North); any other region fails with
     "Resource … was disallowed by Azure: This policy maintains a set of best available regions".
   - App Service plan: **Create new** → pricing tier **B1**
   - Application Insights: **Skip for now**

## 2. Start command

Azure portal (portal.azure.com) → your Web App → **Settings › Configuration** (or **Environment variables**
in the newer menu) → **General settings** → **Startup Command**:

```
cd /home/site/wwwroot && java -Xmx1024m -jar app.jar
```

Save. (The app uses Azure's `PORT` by itself; `../data` from `/home/site/wwwroot` is `/home/site/data`.)

## 3. Upload the data and your keys (once)

1. Portal → your Web App → **Development Tools › Advanced Tools** → **Go** (opens Kudu).
2. Click **File Manager** (or go to `https://<your-app-name>.scm.azurewebsites.net/newui`).
3. Open the folder **`site`** (that is `/home/site`).
   - Upload **`deploy/azure-data.zip`** into it.
   - Upload your **`backend/config.txt`** into it. (Never put `config.txt` in git.)
4. Portal → your Web App → **Development Tools › SSH** → **Go**, then type:

```bash
mkdir -p /home/site/data && cd /home/site/data && jar xf ../azure-data.zip && ls | head
```

You should see `restaurants.txt`, `gtfs`, `road_features.txt` and the other data files.
(`jar xf` unpacks the zip with the Java tool that is already there; `unzip -o ../azure-data.zip` works too if installed.)

## 4. Deploy the program

VS Code → Azure → App Service → right-click your Web App → **Deploy to Web App...** → **Browse** →
choose **`deploy/app.jar`** → confirm. Azure saves it as `/home/site/wwwroot/app.jar` and restarts.

## 5. Open it

`https://<your-app-name>.azurewebsites.net` opens the app (it goes to `member4.html`).
The first start takes about 1–2 minutes (it loads the bus and train timetables). If it says
"Application Error" at first, wait a minute and refresh.

To watch it start: VS Code → right-click the Web App → **Start Streaming Logs** (look for
`Started FoodNotFoundApplication`, `TomTom key loaded`, `Google Places service: key loaded`).

## Updating later

Rebuild `deploy/app.jar` (step 0) and do step 4 again. The data and `config.txt` under `/home/site` stay,
so users, rides and chats are kept.

## Cost

B1 is paid from your student credit while the **App Service plan** exists, even when the app is stopped.
After the hackathon, delete the resource group (portal → Resource groups → `food404` → Delete) to stop the cost.
Check the price and your remaining credit in the portal (Cost Management).

## If something is wrong

| You see | Check |
|---|---|
| "Application Error" for more than 3 minutes | Log stream: a typo in the Startup Command, or out of memory (keep `-Xmx1024m` on B1) |
| Restaurants or buses missing | `/home/site/data` has `restaurants.txt` and `gtfs/` (step 3) |
| No AI, Google cards or live traffic | `/home/site/config.txt` is there and has the keys; restart the app |
| Pages load but nothing works | Open `https://<app>/api/health`: it should say `"status" : "ok"` |

## The way it was actually deployed (Azure CLI, when the portal is slow)

Live address: **https://food404-um-djcve2f2dugjacd7.eastasia-01.azurewebsites.net** (region East Asia, plan B1,
Always On, HTTP/2, HTTPS only). Signed in with `az login` (Azure for Students).

```bash
# start command, runtime Java 17
az webapp config set -g food404 -n food404-um --startup-file "cd /home/site/wwwroot && java -Xmx1024m -jar app.jar"
az webapp config set -g food404 -n food404-um --always-on true --http20-enabled true
az webapp update -g food404 -n food404-um --https-only true

# data and keys, through the Kudu API (the path is in the address, so Git Bash can't rewrite it)
SCM=food404-um-djcve2f2dugjacd7.scm.eastasia-01.azurewebsites.net
TOK=$(az account get-access-token --query accessToken -o tsv)
curl -X PUT -H "Authorization: Bearer $TOK" --data-binary @deploy/azure-data.zip "https://$SCM/api/zip/site/data/"
curl -X PUT -H "If-Match: *" -H "Authorization: Bearer $TOK" --data-binary @backend/config.txt "https://$SCM/api/vfs/site/config.txt"

# the program (after rebuilding deploy/app.jar)
az webapp deploy -g food404 -n food404-um --src-path deploy/app.jar --type jar
```

Watch out in Git Bash: `az ... --target-path /home/site/data` gets rewritten to a Windows path
(`C:/Program Files/Git/home/...`). Use the Kudu URLs above, or set `MSYS_NO_PATHCONV=1` first.
New Azure apps get a unique address (`<name>-<random>.<region>.azurewebsites.net`); `az webapp show ... --query defaultHostName` prints it.
