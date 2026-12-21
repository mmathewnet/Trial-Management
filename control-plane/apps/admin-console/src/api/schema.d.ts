// Generated from services/control-plane-api/openapi.yaml by apps/scripts/api-types.mjs. Do not edit:
// run `npm run generate:api` in apps/ after regenerating openapi.yaml.

export interface paths {
    "/api/v1/jobs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/jobs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["get_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/jobs/{id}:retry": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["retry"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/me": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["me"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/migrations/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["status_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/migrations/waves": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["start"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/migrations/waves/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["wave"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/migrations/waves/{id}:pause": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["pause"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/migrations/waves/{id}:resume": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["resume"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list"];
        put?: never;
        post: operations["create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["history"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}/identity": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["status"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}/identity:repair": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["repair"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}/users/{userId}:reset-credentials": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["resetCredentials"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}:reactivate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["reactivate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/tenants/{id}:suspend": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["suspend"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/internal/v1/tenant-directory/{slug}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["entry"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        Batch: {
            /** Format: int32 */
            batch?: number;
            /** Format: int32 */
            failed?: number;
            /** Format: int32 */
            pending?: number;
            /** Format: int32 */
            running?: number;
            /** Format: int32 */
            succeeded?: number;
            /** Format: int32 */
            total?: number;
        };
        CreateTenantRequest: {
            displayName: string;
            /** Format: email */
            firstAdminEmail: string;
            planCode: string;
            slug: string;
        };
        CreateTenantResponse: {
            /** Format: uuid */
            jobId?: string;
            status?: string;
            /** Format: uuid */
            tenantId?: string;
        };
        CurrentJob: {
            /** Format: uuid */
            id?: string;
            status?: string;
            type?: string;
        };
        DirectoryEntry: {
            dbRole?: string;
            realmName?: string;
            schemaName?: string;
            slug?: string;
            status?: string;
            /** Format: uuid */
            tenantId?: string;
        };
        HistoryResponse: {
            items?: components["schemas"]["StatusHistoryEntry"][];
        };
        IdentityStatus: {
            firstAdminSetUp?: boolean;
            /** Format: date-time */
            inviteSentAt?: string;
            realmStatus?: string;
            /** Format: int32 */
            templateVersion?: number;
        };
        Item: {
            /** Format: date-time */
            appliedAt?: string;
            slug?: string;
            status?: string;
            /** Format: uuid */
            tenantId?: string;
            /** Format: int32 */
            version?: number;
        };
        JobDetails: {
            /** Format: int32 */
            attempts?: number;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            finishedAt?: string;
            /** Format: uuid */
            id?: string;
            lastError?: string;
            /** Format: date-time */
            startedAt?: string;
            status?: string;
            steps?: components["schemas"]["Step"][];
            /** Format: uuid */
            tenantId?: string;
            traceId?: string;
            type?: string;
        };
        JobListItem: {
            /** Format: int32 */
            attempts?: number;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            finishedAt?: string;
            /** Format: uuid */
            id?: string;
            lastError?: string;
            /** Format: date-time */
            startedAt?: string;
            status?: string;
            /** Format: uuid */
            tenantId?: string;
            type?: string;
        };
        JobListResponse: {
            items?: components["schemas"]["JobListItem"][];
            page?: components["schemas"]["Page"];
        };
        Me: {
            clientId?: string;
            name?: string;
            permissions?: string[];
            roles?: string[];
            subject?: string;
        };
        MigrationStatus: {
            counts?: {
                [key: string]: number;
            };
            items?: components["schemas"]["Item"][];
            /** Format: int32 */
            latestVersion?: number;
            page?: components["schemas"]["Page"];
        };
        Page: {
            next?: string;
        };
        StartWaveRequest: {
            /** Format: int32 */
            batchSize?: number;
            /** Format: int32 */
            parallelism?: number;
            /** Format: int32 */
            targetVersion: number;
        };
        StatusChangeRequest: {
            reason: string;
        };
        StatusHistoryEntry: {
            actor?: string;
            /** Format: date-time */
            at?: string;
            fromStatus?: string;
            reason?: string;
            toStatus?: string;
        };
        Step: {
            /** Format: int32 */
            attempts?: number;
            error?: string;
            /** Format: date-time */
            finishedAt?: string;
            name?: string;
            /** Format: int32 */
            position?: number;
            /** Format: date-time */
            startedAt?: string;
            status?: string;
        };
        TenantDetailResponse: {
            /** Format: date-time */
            createdAt?: string;
            currentJob?: components["schemas"]["CurrentJob"];
            displayName?: string;
            firstAdminEmail?: string;
            /** Format: uuid */
            id?: string;
            planCode?: string;
            slug?: string;
            status?: string;
            subdomain?: string;
            /** Format: date-time */
            updatedAt?: string;
        };
        TenantListResponse: {
            items?: components["schemas"]["TenantSummary"][];
            page?: components["schemas"]["Page"];
        };
        TenantSummary: {
            /** Format: date-time */
            createdAt?: string;
            displayName?: string;
            /** Format: uuid */
            id?: string;
            planCode?: string;
            slug?: string;
            status?: string;
            subdomain?: string;
        };
        WaveView: {
            /** Format: int32 */
            batchSize?: number;
            batches?: components["schemas"]["Batch"][];
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            /** Format: double */
            failureThreshold?: number;
            /** Format: date-time */
            finishedAt?: string;
            /** Format: uuid */
            id?: string;
            /** Format: int32 */
            parallelism?: number;
            pauseReason?: string;
            status?: string;
            /** Format: int32 */
            targetVersion?: number;
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    list_1: {
        parameters: {
            query?: {
                tenantId?: string;
                type?: string;
                status?: string;
                "page[size]"?: string;
                "page[after]"?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["JobListResponse"];
                };
            };
        };
    };
    get_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["JobDetails"];
                };
            };
        };
    };
    retry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Job queued again from its failed step */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["JobDetails"];
                };
            };
        };
    };
    me: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Me"];
                };
            };
        };
    };
    status_1: {
        parameters: {
            query?: {
                version?: string;
                status?: string;
                "page[size]"?: string;
                "page[after]"?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MigrationStatus"];
                };
            };
        };
    };
    start: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["StartWaveRequest"];
            };
        };
        responses: {
            /** @description Wave started; its tenants migrate in batches */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["WaveView"];
                };
            };
        };
    };
    wave: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["WaveView"];
                };
            };
        };
    };
    pause: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["WaveView"];
                };
            };
        };
    };
    resume: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["WaveView"];
                };
            };
        };
    };
    list: {
        parameters: {
            query?: {
                query?: string;
                status?: string;
                "page[size]"?: string;
                "page[after]"?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TenantListResponse"];
                };
            };
        };
    };
    create: {
        parameters: {
            query?: never;
            header?: {
                "Idempotency-Key"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateTenantRequest"];
            };
        };
        responses: {
            /** @description Tenant requested; provisioning runs as a job */
            202: {
                headers: {
                    /** @description The new tenant */
                    Location?: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CreateTenantResponse"];
                };
            };
        };
    };
    get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The tenant */
            200: {
                headers: {
                    /** @description Version of the tenant; send it as If-Match on :suspend and :reactivate */
                    ETag?: string;
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TenantDetailResponse"];
                };
            };
        };
    };
    history: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["HistoryResponse"];
                };
            };
        };
    };
    status: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["IdentityStatus"];
                };
            };
        };
    };
    repair: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Repair job queued */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["JobDetails"];
                };
            };
        };
    };
    resetCredentials: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
                userId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Password reset email requested */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    reactivate: {
        parameters: {
            query?: never;
            header?: {
                /** @description ETag from GET /tenants/{id}; optional */
                "If-Match"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["StatusChangeRequest"];
            };
        };
        responses: {
            /** @description The reactivated tenant */
            200: {
                headers: {
                    /** @description New version of the tenant */
                    ETag?: string;
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TenantDetailResponse"];
                };
            };
            /** @description If-Match does not match the tenant's current version; nothing changed */
            412: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": unknown;
                };
            };
        };
    };
    suspend: {
        parameters: {
            query?: never;
            header?: {
                /** @description ETag from GET /tenants/{id}; optional */
                "If-Match"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["StatusChangeRequest"];
            };
        };
        responses: {
            /** @description The suspended tenant */
            200: {
                headers: {
                    /** @description New version of the tenant */
                    ETag?: string;
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TenantDetailResponse"];
                };
            };
            /** @description If-Match does not match the tenant's current version; nothing changed */
            412: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": unknown;
                };
            };
        };
    };
    entry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                slug: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DirectoryEntry"];
                };
            };
        };
    };
}
