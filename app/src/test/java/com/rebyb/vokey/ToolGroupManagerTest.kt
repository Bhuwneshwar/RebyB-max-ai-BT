package com.rebyb.vokey

import com.rebyb.vokey.ai.AIClient
import com.rebyb.vokey.ai.AIMessage
import com.rebyb.vokey.ai.AIProvider
import com.rebyb.vokey.ai.AIRequestConfig
import com.rebyb.vokey.ai.AIResult
import com.rebyb.vokey.ai.AIToolCall
import com.rebyb.vokey.ai.AIToolExecutor
import com.rebyb.vokey.ai.AIToolSchema
import com.rebyb.vokey.ai.ToolGroupValidator
import com.rebyb.vokey.ai.ToolParamType
import com.rebyb.vokey.ui.AiProviderType
import com.rebyb.vokey.ui.AssistantSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolGroupManagerTest {

    @Test
    fun identifierSanitizationProducesValidFunctionNamesAndAvoidsReservedCollisions() {
        assertEquals("message_Tools", ToolGroupValidator.sanitizeIdentifier("message Tools!"))
        assertEquals("t_123macro", ToolGroupValidator.sanitizeIdentifier("123macro"))
        assertEquals("execute_group_tool_custom", ToolGroupValidator.sanitizeIdentifier("execute_group_tool"))
        assertEquals("reject_call_custom", ToolGroupValidator.sanitizeIdentifier("reject_call"))
        assertEquals("set_bluetooth_custom", ToolGroupValidator.sanitizeIdentifier("set_bluetooth"))
        assertEquals("phone_number", ToolGroupValidator.sanitizeParamName("phone number!"))
    }

    @Test
    fun requiredParametersAreEnforcedWhileOptionalParametersRemainOptional() {
        val sampleGroup = ToolGroupValidator.createSampleMessageToolsGroup()
        val whatsAppTool = sampleGroup.tools.first { it.name == "sendWhatsAppMessage" }

        val missingBoth = ToolGroupValidator.findMissingRequiredParams(whatsAppTool, emptyMap())
        assertEquals(listOf("recipient", "message"), missingBoth)

        val missingMessage = ToolGroupValidator.findMissingRequiredParams(
            whatsAppTool,
            mapOf("recipient" to "Suraj")
        )
        assertEquals(listOf("message"), missingMessage)

        val validWithoutOptional = ToolGroupValidator.findMissingRequiredParams(
            whatsAppTool,
            mapOf("recipient" to "Suraj", "message" to "Hello")
        )
        assertTrue(validWithoutOptional.isEmpty())

        val normalized = ToolGroupValidator.normalizeProvidedParams(
            whatsAppTool,
            mapOf("RECIPIENT" to " Suraj ", "message" to "Aa raha hoon", "ignored" to "x")
        )
        assertEquals(
            mapOf("recipient" to "Suraj", "message" to "Aa raha hoon"),
            normalized
        )
    }

    @Test
    fun aiClientSupportsTwoStepMcpGroupDiscoveryAndExecutionRoundTrip() = runBlocking {
        var step = 0
        var executedGroupCall = false

        val fakeExecutor = object : AIToolExecutor {
            override fun availableTools(settings: AssistantSettings): List<AIToolSchema> = listOf(
                AIToolSchema(
                    name = "messageTools",
                    description = "Messaging tools",
                    parametersJsonString = """{"type":"object","properties":{}}"""
                ),
                AIToolSchema(
                    name = "execute_group_tool",
                    description = "Execute group tool",
                    parametersJsonString = """{"type":"object","properties":{}}"""
                )
            )

            override fun execute(name: String, argumentsJson: String): String {
                return when (name) {
                    "messageTools" -> """{"group_name":"messageTools","tools":[{"tool_name":"sendWhatsAppMessage"}]}"""
                    "execute_group_tool" -> {
                        executedGroupCall = true
                        """{"ok":true,"tool_name":"sendWhatsAppMessage"}"""
                    }
                    else -> """{"error":"unknown"}"""
                }
            }
        }

        val fakeProvider = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult {
                step++
                return when (step) {
                    1 -> AIResult.ToolCalls(listOf(AIToolCall("c1", "messageTools", "{}")))
                    2 -> AIResult.ToolCalls(
                        listOf(
                            AIToolCall(
                                "c2",
                                "execute_group_tool",
                                """{"group_name":"messageTools","tool_name":"sendWhatsAppMessage","params_json":"{\"recipient\":\"Suraj\",\"message\":\"Hi\"}"}"""
                            )
                        )
                    )
                    else -> {
                        onChunk("Boss, Suraj ko WhatsApp message bhej diya hai.")
                        AIResult.Success("Boss, Suraj ko WhatsApp message bhej diya hai.")
                    }
                }
            }
        }

        val client = AIClient(
            openAiProvider = fakeProvider,
            geminiNativeProvider = fakeProvider,
            toolExecutor = fakeExecutor
        )
        val settings = AssistantSettings(
            aiProvider = AiProviderType.OPENAI_COMPATIBLE,
            aiApiKey = "test-key",
            enableAiTools = true,
            enableCustomToolGroups = true
        )

        val result = client.generateReply(settings, emptyList(), "Suraj ko WhatsApp par Hi bhejo") {}
        assertTrue(result is AIResult.Success)
        assertTrue(executedGroupCall)
        assertEquals(3, step)
    }

    @Test
    fun parseToolsFromJsonSchemaSupportsOpenAiArrayAndMarkdownFences() {
        val raw = """
            ```json
            [
              {
                "type": "function",
                "function": {
                  "name": "sendWhatsAppMessage",
                  "description": "Send WhatsApp text",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "recipient": {"type": "string", "description": "Contact name"},
                      "retry_count": {"type": "integer", "description": "Retries"},
                      "is_business": {"type": "boolean", "description": "Use WA Business"}
                    },
                    "required": ["recipient"]
                  }
                }
              }
            ]
            ```
        """.trimIndent()

        val result = ToolGroupValidator.parseToolsFromJsonSchema(raw)
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals(1, parsed.tools.size)
        val tool = parsed.tools.first()
        assertEquals("sendWhatsAppMessage", tool.name)
        assertEquals("Send WhatsApp text", tool.description)
        assertEquals(3, tool.params.size)
        assertEquals(ToolParamType.STRING, tool.params[0].type)
        assertTrue(tool.params[0].required)
        assertEquals(ToolParamType.NUMBER, tool.params[1].type)
        assertTrue(!tool.params[1].required)
        assertEquals(ToolParamType.BOOLEAN, tool.params[2].type)
    }

    @Test
    fun parseToolsFromJsonSchemaSupportsVokeyGroupAndAnthropicSchema() {
        val raw = """
            {
              "group_name": "homeTools",
              "description": "Smart home macros",
              "tools": [
                {
                  "name": "setAcTemp",
                  "description": "Adjust AC temperature",
                  "input_schema": {
                    "type": "object",
                    "properties": {
                      "temp": {"type": "number", "description": "Celsius"}
                    },
                    "required": ["temp"]
                  }
                },
                {
                  "tool_name": "toggleLights",
                  "description": "Turn lights on or off",
                  "params": [
                    {"name": "room", "type": "string", "description": "Room name", "required": true}
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = ToolGroupValidator.parseToolsFromJsonSchema(raw)
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals("homeTools", parsed.suggestedGroupName)
        assertEquals("Smart home macros", parsed.suggestedGroupDescription)
        assertEquals(2, parsed.tools.size)
        assertEquals("setAcTemp", parsed.tools[0].name)
        assertEquals(ToolParamType.NUMBER, parsed.tools[0].params.first().type)
        assertEquals("toggleLights", parsed.tools[1].name)
        assertEquals("room", parsed.tools[1].params.first().name)
    }

    @Test
    fun parseParamsFromJsonSchemaParsesObjectSchemaAndRejectsInvalidJson() {
        val validSchema = """
            {
              "type": "object",
              "properties": {
                "query": {"type": "string", "description": "Search text"},
                "limit": {"type": "integer"}
              },
              "required": ["query"]
            }
        """.trimIndent()

        val valid = ToolGroupValidator.parseParamsFromJsonSchema(validSchema)
        assertTrue(valid.isSuccess)
        val params = valid.getOrThrow()
        assertEquals(2, params.size)
        assertEquals("query", params[0].name)
        assertTrue(params[0].required)
        assertEquals(ToolParamType.NUMBER, params[1].type)
        assertTrue(!params[1].required)

        val invalid = ToolGroupValidator.parseToolsFromJsonSchema("{not valid json")
        assertTrue(invalid.isFailure)
    }
}
