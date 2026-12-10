<#import "template.ftl" as layout>
<#import "field.ftl" as field>
<#import "buttons.ftl" as buttons>
<#import "social-providers.ftl" as identityProviders>
<#import "passkeys.ftl" as passkeys>
<@layout.registrationLayout displayMessage=!messagesPerField.existsError('username','password') displayInfo=realm.password && realm.registrationAllowed && !registrationDisabled??; section>
<!-- template: login.ftl -->

    <#if section = "header">
        <span class="inpartner-title-accent">${msg("inpartnerLoginAccent")}</span> ${msg("inpartnerLoginRest")}
    <#elseif section = "form">
        <div id="kc-form">
          <div id="kc-form-wrapper">
            <#if realm.password>
                <form id="kc-form-login" class="${properties.kcFormClass!}" onsubmit="login.disabled = true; return true;" action="${url.loginAction}" method="post" novalidate="novalidate">
                    <#if !usernameHidden??>
                        <#assign label>
                            <#if !realm.loginWithEmailAllowed>${msg("username")}<#elseif !realm.registrationEmailAsUsername>${msg("usernameOrEmail")}<#else>${msg("email")}</#if>
                        </#assign>
                        <#assign usernameError = messagesPerField.getFirstError('username','password')>
                        <div class="${properties.kcFormGroupClass} inpartner-underline-field">
                            <div class="${properties.kcFormGroupLabelClass}">
                                <label for="username" class="${properties.kcFormLabelClass}">
                                    <span class="${properties.kcFormLabelTextClass}">${label}</span>
                                </label>
                            </div>
                            <span class="${properties.kcInputClass} <#if usernameError?has_content>${properties.kcError}</#if>">
                                <input id="username" name="username" value="${login.username!''}" type="text"
                                       placeholder="${msg('inpartnerEmailPlaceholder')}"
                                       autocomplete="${(enableWebAuthnConditionalUI?has_content)?then('username webauthn', 'username')}"
                                       autofocus
                                       aria-invalid="<#if usernameError?has_content>true</#if>"/>
                                <@field.errorIcon error=usernameError/>
                            </span>
                            <div id="input-error-container-username">
                                <#if usernameError?has_content>
                                    <div class="${properties.kcFormHelperTextClass}" aria-live="polite">
                                        <div class="${properties.kcInputHelperTextClass}">
                                            <div class="${properties.kcInputHelperTextItemClass} ${properties.kcError}" id="input-error-username">
                                                <span class="${properties.kcInputErrorMessageClass}">${usernameError}</span>
                                            </div>
                                        </div>
                                    </div>
                                </#if>
                            </div>
                        </div>
                    </#if>

                    <#if usernameHidden??>
                        <#assign passwordError = messagesPerField.get('password')>
                    <#else>
                        <#assign passwordError = "">
                    </#if>
                    <div class="${properties.kcFormGroupClass} inpartner-underline-field">
                        <div class="${properties.kcFormGroupLabelClass}">
                            <label for="password" class="${properties.kcFormLabelClass}">
                                <span class="${properties.kcFormLabelTextClass}">${msg("password")}</span>
                            </label>
                        </div>
                        <div class="${properties.kcInputGroup}">
                            <div class="${properties.kcInputGroupItemClass} ${properties.kcFill}">
                                <span class="${properties.kcInputClass} <#if passwordError?has_content>${properties.kcError}</#if>">
                                    <input id="password" name="password" type="password"
                                           placeholder="••••••••••••"
                                           autocomplete="current-password"
                                           <#if usernameHidden??>autofocus</#if>
                                           aria-invalid="<#if passwordError?has_content>true</#if>"/>
                                    <@field.errorIcon error=passwordError/>
                                </span>
                            </div>
                            <div class="${properties.kcInputGroupItemClass}">
                                <button class="${properties.kcFormPasswordVisibilityButtonClass}" type="button"
                                        aria-label="${msg('showPassword')}"
                                        aria-controls="password" data-password-toggle
                                        data-icon-show="${properties.kcFormPasswordVisibilityIconShow}"
                                        data-icon-hide="${properties.kcFormPasswordVisibilityIconHide}"
                                        data-label-show="${msg('showPassword')}"
                                        data-label-hide="${msg('hidePassword')}"
                                        id="password-show-password">
                                    <i class="${properties.kcFormPasswordVisibilityIconShow}" aria-hidden="true"></i>
                                </button>
                            </div>
                        </div>
                        <#if passwordError?has_content>
                            <div id="input-error-container-password">
                                <div class="${properties.kcFormHelperTextClass}" aria-live="polite">
                                    <div class="${properties.kcInputHelperTextClass}">
                                        <div class="${properties.kcInputHelperTextItemClass} ${properties.kcError}" id="input-error-password">
                                            <span class="${properties.kcInputErrorMessageClass}">${passwordError}</span>
                                        </div>
                                    </div>
                                </div>
                            </div>
                        </#if>
                    </div>

                    <#if (realm.rememberMe && !usernameHidden??) || realm.resetPasswordAllowed>
                        <div class="inpartner-form-options">
                            <#if realm.rememberMe && !usernameHidden??>
                                <@field.checkbox name="rememberMe" label=msg("rememberMe") value=login.rememberMe?? />
                            </#if>
                            <#if realm.resetPasswordAllowed>
                                <a class="inpartner-forgot-link" href="${url.loginResetCredentialsUrl}">${msg("doForgotPassword")}</a>
                            </#if>
                        </div>
                    </#if>

                    <input type="hidden" id="id-hidden-input" name="credentialId" <#if auth.selectedCredential?has_content>value="${auth.selectedCredential}"</#if>/>
                    <@buttons.loginButton />
                </form>
            </#if>
            </div>
        </div>
        <@passkeys.conditionalUIData />
    <#elseif section = "socialProviders" >
        <#if realm.password && social.providers?? && social.providers?has_content>
            <@identityProviders.show social=social/>
        </#if>
    <#elseif section = "info" >
        <#if realm.password && realm.registrationAllowed && !registrationDisabled??>
            <div id="kc-registration-container">
                <div id="kc-registration">
                    <span>${msg("noAccount")} <a href="${url.registrationUrl}">${msg("doRegister")}</a></span>
                </div>
            </div>
        </#if>
    </#if>

</@layout.registrationLayout>
