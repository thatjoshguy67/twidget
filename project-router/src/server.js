import { createRouter } from "./service.js";

createRouter(process.env).listen(8080, "::", () => console.log("Private project router ready"));
