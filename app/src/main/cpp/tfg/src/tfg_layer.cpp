#define VK_USE_PLATFORM_ANDROID_KHR
#include <vulkan/vulkan.h>
#include <vulkan/vk_layer.h>
#ifndef VK_LAYER_EXPORT
#define VK_LAYER_EXPORT __attribute__((visibility("default")))
#endif
#include <android/log.h>
#include <time.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include "downsample_luma_spv.h"
#include "optical_flow_spv.h"
#include "flow_smooth_spv.h"
#include "interpolate_warp_spv.h"

#define LOG_TAG "TFG"
#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define ALOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define ALOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr const char* LAYER_NAME = "VK_LAYER_TFG_framegen";
static constexpr const char* LAYER_DESC = "TFG - Turnip Optical-Flow Frame Generation Layer";

static inline void* dispatchKey(const void* obj) {
    return *reinterpret_cast<void* const*>(obj);
}

static uint64_t nowNs() {
    struct timespec ts {};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return uint64_t(ts.tv_sec) * 1000000000ULL + uint64_t(ts.tv_nsec);
}

struct TfgControl {
    bool enabled = true;
    int targetFps = 45;
    uint64_t lastReadNs = 0;
    uint64_t lastStatsNs = 0;
    uint64_t originalCount = 0;
    uint64_t visualCount = 0;
    std::string directory;
    std::mutex mutex;
};

struct TfgControlSnapshot {
    bool enabled;
    int targetFps;
};

static TfgControl gTfgControl;

static TfgControlSnapshot readControl() {
    std::lock_guard<std::mutex> lk(gTfgControl.mutex);
    uint64_t now = nowNs();
    if (gTfgControl.directory.empty()) {
        const char* dir = std::getenv("REALMDECK_TFG_DIR");
        if (dir && dir[0] == '/') gTfgControl.directory = dir;
    }
    if (now - gTfgControl.lastReadNs >= 200000000ULL) {
        gTfgControl.lastReadNs = now;
        if (!gTfgControl.directory.empty()) {
            std::string path = gTfgControl.directory + "/control";
            FILE* file = std::fopen(path.c_str(), "r");
            if (file) {
                int enabled = -1, target = 0;
                if (std::fscanf(file, "%d %d", &enabled, &target) == 2 &&
                    (enabled == 0 || enabled == 1) &&
                    (target == 30 || target == 45 || target == 60)) {
                    gTfgControl.enabled = enabled != 0;
                    gTfgControl.targetFps = target;
                }
                std::fclose(file);
            }
        }
    }
    return {gTfgControl.enabled, gTfgControl.targetFps};
}

static void recordAccepted(bool generated) {
    std::lock_guard<std::mutex> lk(gTfgControl.mutex);
    uint64_t now = nowNs();
    if (generated) ++gTfgControl.visualCount;
    else {
        ++gTfgControl.originalCount;
        ++gTfgControl.visualCount;
    }
    if (gTfgControl.directory.empty()) return;
    if (!gTfgControl.lastStatsNs) {
        gTfgControl.lastStatsNs = now;
        return;
    }
    if (now - gTfgControl.lastStatsNs < 1000000000ULL) return;
    uint64_t elapsed = now - gTfgControl.lastStatsNs;
    if (elapsed == 0) return;
    char content[64];
    std::snprintf(content, sizeof(content), "%.1f %.1f\n",
                  double(gTfgControl.originalCount) * 1e9 / double(elapsed),
                  double(gTfgControl.visualCount) * 1e9 / double(elapsed));
    std::string tmp = gTfgControl.directory + "/stats.tmp";
    std::string path = gTfgControl.directory + "/stats";
    FILE* file = std::fopen(tmp.c_str(), "w");
    if (file) {
        std::fputs(content, file);
        if (std::fclose(file) == 0) std::rename(tmp.c_str(), path.c_str());
    }
    gTfgControl.originalCount = 0;
    gTfgControl.visualCount = 0;
    gTfgControl.lastStatsNs = now;
}

static uint64_t sleepUntil(uint64_t deadlineNs) {
    uint64_t now = nowNs();
    if (now < deadlineNs) {
        struct timespec deadline {
            time_t(deadlineNs / 1000000000ULL),
            long(deadlineNs % 1000000000ULL)
        };
        while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &deadline, nullptr) == EINTR) {}
    }
    return nowNs();
}

struct InstanceData {
    VkInstance instance = VK_NULL_HANDLE;
    PFN_vkGetInstanceProcAddr nextGetInstanceProcAddr = nullptr;
    PFN_vkDestroyInstance DestroyInstance = nullptr;
    PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices = nullptr;
    PFN_vkGetPhysicalDeviceMemoryProperties GetPhysicalDeviceMemoryProperties = nullptr;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties GetPhysicalDeviceQueueFamilyProperties = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR GetPhysicalDeviceSurfaceCapabilitiesKHR = nullptr;
    PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties = nullptr;
};

struct ImageAlloc {
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory mem = VK_NULL_HANDLE;
    VkImageView view = VK_NULL_HANDLE;
};

struct FrameSlot {
    static constexpr int MAX_SUB = 3; // supports up to 4x (3 generated frames)
    VkCommandBuffer flowCmd = VK_NULL_HANDLE;
    VkCommandBuffer subCmd[MAX_SUB] = {};
    VkFence fence = VK_NULL_HANDLE;
    VkFence subFence[MAX_SUB] = {};
    VkSemaphore flowDoneSem = VK_NULL_HANDLE;
    VkSemaphore subAcqSem[MAX_SUB] = {};
    VkSemaphore subChainSem[MAX_SUB] = {};
};

struct SwapchainData {
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    uint32_t width = 0;
    uint32_t height = 0;
    uint32_t pyrW[3] = {};
    uint32_t pyrH[3] = {};
    VkFormat format = VK_FORMAT_UNDEFINED;
    std::vector<VkImage> scImages;
    std::vector<VkSemaphore> presentSemaphores;

    bool gpuReady = false;
    bool gpuFailed = false;
    bool hasPrev = false;
    int currSlot = 0;
    uint64_t prevPresentNs = 0;
    uint64_t nextGeneratedNs = 0;
    uint64_t nextOriginalNs = 0;
    uint64_t frameCounter = 0;
    uint64_t fgGenerated = 0;
    bool controlInitialized = false;
    bool controlEnabled = true;
    int controlTargetFps = 45;

    uint32_t queueFamilyIndex = 0;
    VkCommandPool cmdPool = VK_NULL_HANDLE;
    VkSampler linearSampler = VK_NULL_HANDLE;

    ImageAlloc hist[2];
    ImageAlloc luma[3][2];
    ImageAlloc flowPyr[3]; // 0=L0(1/4), 1=L1(1/8), 2=L2(1/16)
    ImageAlloc smoothFlowTex;
    ImageAlloc interpOut;

    VkDescriptorPool descPool = VK_NULL_HANDLE;
    VkDescriptorSetLayout dsLayoutLuma = VK_NULL_HANDLE;
    VkDescriptorSetLayout dsLayoutFlow = VK_NULL_HANDLE;
    VkDescriptorSetLayout dsLayoutSmooth = VK_NULL_HANDLE;
    VkDescriptorSetLayout dsLayoutInterp = VK_NULL_HANDLE;
    VkPipelineLayout plLayoutLuma = VK_NULL_HANDLE;
    VkPipelineLayout plLayoutFlow = VK_NULL_HANDLE;
    VkPipelineLayout plLayoutSmooth = VK_NULL_HANDLE;
    VkPipelineLayout plLayoutInterp = VK_NULL_HANDLE;
    VkPipeline pipeLuma = VK_NULL_HANDLE;
    VkPipeline pipeFlow = VK_NULL_HANDLE;
    VkPipeline pipeSmooth = VK_NULL_HANDLE;
    VkPipeline pipeInterp = VK_NULL_HANDLE;

    VkDescriptorSet dsLuma[3][2] = {};
    VkDescriptorSet dsFlow[3][2] = {};
    VkDescriptorSet dsSmooth = VK_NULL_HANDLE;
    VkDescriptorSet dsInterp[2] = {};

    static constexpr int RING = 3;
    FrameSlot slots[RING];
    int ringIdx = 0;
};

struct DeviceData {
    VkDevice device = VK_NULL_HANDLE;
    VkPhysicalDevice physDev = VK_NULL_HANDLE;
    InstanceData* inst = nullptr;
    bool hasDisplayTiming = false;
    PFN_vkGetDeviceProcAddr nextGetDeviceProcAddr = nullptr;
    PFN_vkDestroyDevice DestroyDevice = nullptr;
    PFN_vkGetDeviceQueue GetDeviceQueue = nullptr;
    PFN_vkGetDeviceQueue2 GetDeviceQueue2 = nullptr;
    PFN_vkCreateSwapchainKHR CreateSwapchainKHR = nullptr;
    PFN_vkDestroySwapchainKHR DestroySwapchainKHR = nullptr;
    PFN_vkGetSwapchainImagesKHR GetSwapchainImagesKHR = nullptr;
    PFN_vkAcquireNextImageKHR AcquireNextImageKHR = nullptr;
    PFN_vkQueuePresentKHR QueuePresentKHR = nullptr;
    PFN_vkQueueSubmit QueueSubmit = nullptr;
    PFN_vkDeviceWaitIdle DeviceWaitIdle = nullptr;

    PFN_vkCreateCommandPool CreateCommandPool = nullptr;
    PFN_vkDestroyCommandPool DestroyCommandPool = nullptr;
    PFN_vkAllocateCommandBuffers AllocateCommandBuffers = nullptr;
    PFN_vkBeginCommandBuffer BeginCommandBuffer = nullptr;
    PFN_vkEndCommandBuffer EndCommandBuffer = nullptr;
    PFN_vkResetCommandBuffer ResetCommandBuffer = nullptr;
    PFN_vkCreateFence CreateFence = nullptr;
    PFN_vkDestroyFence DestroyFence = nullptr;
    PFN_vkWaitForFences WaitForFences = nullptr;
    PFN_vkResetFences ResetFences = nullptr;
    PFN_vkCreateSemaphore CreateSemaphore = nullptr;
    PFN_vkDestroySemaphore DestroySemaphore = nullptr;

    PFN_vkCreateImage CreateImage = nullptr;
    PFN_vkDestroyImage DestroyImage = nullptr;
    PFN_vkGetImageMemoryRequirements GetImageMemoryRequirements = nullptr;
    PFN_vkAllocateMemory AllocateMemory = nullptr;
    PFN_vkFreeMemory FreeMemory = nullptr;
    PFN_vkBindImageMemory BindImageMemory = nullptr;
    PFN_vkCreateImageView CreateImageView = nullptr;
    PFN_vkDestroyImageView DestroyImageView = nullptr;
    PFN_vkCreateSampler CreateSampler = nullptr;
    PFN_vkDestroySampler DestroySampler = nullptr;

    PFN_vkCreateShaderModule CreateShaderModule = nullptr;
    PFN_vkDestroyShaderModule DestroyShaderModule = nullptr;
    PFN_vkCreateDescriptorSetLayout CreateDescriptorSetLayout = nullptr;
    PFN_vkDestroyDescriptorSetLayout DestroyDescriptorSetLayout = nullptr;
    PFN_vkCreateDescriptorPool CreateDescriptorPool = nullptr;
    PFN_vkDestroyDescriptorPool DestroyDescriptorPool = nullptr;
    PFN_vkAllocateDescriptorSets AllocateDescriptorSets = nullptr;
    PFN_vkUpdateDescriptorSets UpdateDescriptorSets = nullptr;
    PFN_vkCreatePipelineLayout CreatePipelineLayout = nullptr;
    PFN_vkDestroyPipelineLayout DestroyPipelineLayout = nullptr;
    PFN_vkCreateComputePipelines CreateComputePipelines = nullptr;
    PFN_vkDestroyPipeline DestroyPipeline = nullptr;

    PFN_vkCmdPipelineBarrier CmdPipelineBarrier = nullptr;
    PFN_vkCmdBlitImage CmdBlitImage = nullptr;
    PFN_vkCmdBindPipeline CmdBindPipeline = nullptr;
    PFN_vkCmdBindDescriptorSets CmdBindDescriptorSets = nullptr;
    PFN_vkCmdPushConstants CmdPushConstants = nullptr;
    PFN_vkCmdDispatch CmdDispatch = nullptr;

    uint32_t defaultComputeQueueFamily = 0;
    std::unordered_map<VkQueue, uint32_t> queueFamilies;
};

static std::mutex gLock;
static std::unordered_map<void*, InstanceData*> gInstances;
static std::unordered_map<void*, InstanceData*> gPhysDevs;
static std::unordered_map<void*, DeviceData*> gDevices;
static std::unordered_map<VkSwapchainKHR, SwapchainData*> gSwapchains;

static uint32_t findMemType(DeviceData* dd, uint32_t typeBits, VkMemoryPropertyFlags props) {
    VkPhysicalDeviceMemoryProperties mp{};
    dd->inst->GetPhysicalDeviceMemoryProperties(dd->physDev, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++) {
        if ((typeBits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & props) == props) {
            return i;
        }
    }
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++) {
        if (typeBits & (1u << i)) return i;
    }
    return 0;
}

static bool createImageAlloc(DeviceData* dd, uint32_t w, uint32_t h, VkFormat fmt,
                             VkImageUsageFlags usage, ImageAlloc& out) {
    VkImageCreateInfo ici{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ici.imageType = VK_IMAGE_TYPE_2D;
    ici.format = fmt;
    ici.extent = {w, h, 1};
    ici.mipLevels = 1;
    ici.arrayLayers = 1;
    ici.samples = VK_SAMPLE_COUNT_1_BIT;
    ici.tiling = VK_IMAGE_TILING_OPTIMAL;
    ici.usage = usage;
    ici.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ici.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (dd->CreateImage(dd->device, &ici, nullptr, &out.image) != VK_SUCCESS) return false;

    VkMemoryRequirements mr{};
    dd->GetImageMemoryRequirements(dd->device, out.image, &mr);

    VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    mai.allocationSize = mr.size;
    mai.memoryTypeIndex = findMemType(dd, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (dd->AllocateMemory(dd->device, &mai, nullptr, &out.mem) != VK_SUCCESS) return false;
    if (dd->BindImageMemory(dd->device, out.image, out.mem, 0) != VK_SUCCESS) return false;

    VkImageViewCreateInfo ivci{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    ivci.image = out.image;
    ivci.viewType = VK_IMAGE_VIEW_TYPE_2D;
    ivci.format = fmt;
    ivci.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    return dd->CreateImageView(dd->device, &ivci, nullptr, &out.view) == VK_SUCCESS;
}

static void destroyImageAlloc(DeviceData* dd, ImageAlloc& a) {
    if (a.view) dd->DestroyImageView(dd->device, a.view, nullptr);
    if (a.image) dd->DestroyImage(dd->device, a.image, nullptr);
    if (a.mem) dd->FreeMemory(dd->device, a.mem, nullptr);
    a = {};
}

static bool createComputePipe(DeviceData* dd, const uint32_t* code, size_t bytes,
                              const std::vector<VkDescriptorSetLayoutBinding>& bindings,
                              uint32_t pushSize,
                              VkDescriptorSetLayout& outDsLayout,
                              VkPipelineLayout& outPipeLayout,
                              VkPipeline& outPipe) {
    VkDescriptorSetLayoutCreateInfo dlci{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    dlci.bindingCount = uint32_t(bindings.size());
    dlci.pBindings = bindings.data();
    if (dd->CreateDescriptorSetLayout(dd->device, &dlci, nullptr, &outDsLayout) != VK_SUCCESS)
        return false;

    VkPushConstantRange pcr{VK_SHADER_STAGE_COMPUTE_BIT, 0, pushSize};
    VkPipelineLayoutCreateInfo plci{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    plci.setLayoutCount = 1;
    plci.pSetLayouts = &outDsLayout;
    plci.pushConstantRangeCount = pushSize ? 1 : 0;
    plci.pPushConstantRanges = pushSize ? &pcr : nullptr;
    if (dd->CreatePipelineLayout(dd->device, &plci, nullptr, &outPipeLayout) != VK_SUCCESS)
        return false;

    VkShaderModuleCreateInfo smci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    smci.codeSize = bytes;
    smci.pCode = code;
    VkShaderModule mod = VK_NULL_HANDLE;
    if (dd->CreateShaderModule(dd->device, &smci, nullptr, &mod) != VK_SUCCESS)
        return false;

    VkComputePipelineCreateInfo cpci{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
    cpci.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpci.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpci.stage.module = mod;
    cpci.stage.pName = "main";
    cpci.layout = outPipeLayout;
    VkResult res = dd->CreateComputePipelines(dd->device, VK_NULL_HANDLE, 1, &cpci, nullptr, &outPipe);
    dd->DestroyShaderModule(dd->device, mod, nullptr);
    return res == VK_SUCCESS;
}

static void destroySwapchainGpu(DeviceData* dd, SwapchainData* sd) {
    if (!sd->gpuReady && !sd->cmdPool) return;
    if (dd->DeviceWaitIdle) dd->DeviceWaitIdle(dd->device);
    for (int i = 0; i < SwapchainData::RING; i++) {
        if (sd->slots[i].fence) dd->DestroyFence(dd->device, sd->slots[i].fence, nullptr);
        if (sd->slots[i].flowDoneSem) dd->DestroySemaphore(dd->device, sd->slots[i].flowDoneSem, nullptr);
        for (int s = 0; s < FrameSlot::MAX_SUB; s++) {
            if (sd->slots[i].subFence[s]) dd->DestroyFence(dd->device, sd->slots[i].subFence[s], nullptr);
            if (sd->slots[i].subAcqSem[s]) dd->DestroySemaphore(dd->device, sd->slots[i].subAcqSem[s], nullptr);
            if (sd->slots[i].subChainSem[s]) dd->DestroySemaphore(dd->device, sd->slots[i].subChainSem[s], nullptr);
        }
        sd->slots[i] = {};
    }
    for (VkSemaphore semaphore : sd->presentSemaphores) {
        if (semaphore) dd->DestroySemaphore(dd->device, semaphore, nullptr);
    }
    sd->presentSemaphores.clear();
    if (sd->pipeLuma) dd->DestroyPipeline(dd->device, sd->pipeLuma, nullptr);
    if (sd->pipeFlow) dd->DestroyPipeline(dd->device, sd->pipeFlow, nullptr);
    if (sd->pipeSmooth) dd->DestroyPipeline(dd->device, sd->pipeSmooth, nullptr);
    if (sd->pipeInterp) dd->DestroyPipeline(dd->device, sd->pipeInterp, nullptr);
    if (sd->plLayoutLuma) dd->DestroyPipelineLayout(dd->device, sd->plLayoutLuma, nullptr);
    if (sd->plLayoutFlow) dd->DestroyPipelineLayout(dd->device, sd->plLayoutFlow, nullptr);
    if (sd->plLayoutSmooth) dd->DestroyPipelineLayout(dd->device, sd->plLayoutSmooth, nullptr);
    if (sd->plLayoutInterp) dd->DestroyPipelineLayout(dd->device, sd->plLayoutInterp, nullptr);
    if (sd->descPool) dd->DestroyDescriptorPool(dd->device, sd->descPool, nullptr);
    if (sd->dsLayoutLuma) dd->DestroyDescriptorSetLayout(dd->device, sd->dsLayoutLuma, nullptr);
    if (sd->dsLayoutFlow) dd->DestroyDescriptorSetLayout(dd->device, sd->dsLayoutFlow, nullptr);
    if (sd->dsLayoutSmooth) dd->DestroyDescriptorSetLayout(dd->device, sd->dsLayoutSmooth, nullptr);
    if (sd->dsLayoutInterp) dd->DestroyDescriptorSetLayout(dd->device, sd->dsLayoutInterp, nullptr);
    if (sd->linearSampler) dd->DestroySampler(dd->device, sd->linearSampler, nullptr);
    destroyImageAlloc(dd, sd->hist[0]);
    destroyImageAlloc(dd, sd->hist[1]);
    for (int lvl = 0; lvl < 3; lvl++) {
        destroyImageAlloc(dd, sd->luma[lvl][0]);
        destroyImageAlloc(dd, sd->luma[lvl][1]);
        destroyImageAlloc(dd, sd->flowPyr[lvl]);
    }
    destroyImageAlloc(dd, sd->smoothFlowTex);
    destroyImageAlloc(dd, sd->interpOut);
    if (sd->cmdPool) dd->DestroyCommandPool(dd->device, sd->cmdPool, nullptr);
    sd->cmdPool = VK_NULL_HANDLE;
    sd->gpuReady = false;
}

static bool initSwapchainGpu(DeviceData* dd, SwapchainData* sd, uint32_t queueFamily) {
    sd->queueFamilyIndex = queueFamily;
    sd->pyrW[0] = std::max(16u, sd->width / 4);
    sd->pyrH[0] = std::max(16u, sd->height / 4);
    sd->pyrW[1] = std::max(8u, sd->pyrW[0] / 2);
    sd->pyrH[1] = std::max(8u, sd->pyrH[0] / 2);
    sd->pyrW[2] = std::max(4u, sd->pyrW[1] / 2);
    sd->pyrH[2] = std::max(4u, sd->pyrH[1] / 2);

    VkCommandPoolCreateInfo cpci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    cpci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cpci.queueFamilyIndex = queueFamily;
    if (dd->CreateCommandPool(dd->device, &cpci, nullptr, &sd->cmdPool) != VK_SUCCESS)
        return false;

    VkSamplerCreateInfo sci{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    sci.magFilter = VK_FILTER_LINEAR;
    sci.minFilter = VK_FILTER_LINEAR;
    sci.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    sci.addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sci.addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sci.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    if (dd->CreateSampler(dd->device, &sci, nullptr, &sd->linearSampler) != VK_SUCCESS)
        return false;

    const VkImageUsageFlags rwUsage =
        VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
        VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT;

    if (!createImageAlloc(dd, sd->width, sd->height, VK_FORMAT_R16G16B16A16_SFLOAT, rwUsage, sd->hist[0]) ||
        !createImageAlloc(dd, sd->width, sd->height, VK_FORMAT_R16G16B16A16_SFLOAT, rwUsage, sd->hist[1]) ||
        !createImageAlloc(dd, sd->pyrW[0], sd->pyrH[0], VK_FORMAT_R16G16B16A16_SFLOAT, rwUsage, sd->smoothFlowTex) ||
        !createImageAlloc(dd, sd->width, sd->height, VK_FORMAT_R16G16B16A16_SFLOAT, rwUsage, sd->interpOut)) {
        return false;
    }
    for (int lvl = 0; lvl < 3; lvl++) {
        if (!createImageAlloc(dd, sd->pyrW[lvl], sd->pyrH[lvl], VK_FORMAT_R16G16_SFLOAT, rwUsage, sd->luma[lvl][0]) ||
            !createImageAlloc(dd, sd->pyrW[lvl], sd->pyrH[lvl], VK_FORMAT_R16G16_SFLOAT, rwUsage, sd->luma[lvl][1]) ||
            !createImageAlloc(dd, sd->pyrW[lvl], sd->pyrH[lvl], VK_FORMAT_R16G16B16A16_SFLOAT, rwUsage, sd->flowPyr[lvl])) {
            return false;
        }
    }

    if (!createComputePipe(dd, downsample_luma_spv, sizeof(downsample_luma_spv),
                           {{0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr}},
                           20, sd->dsLayoutLuma, sd->plLayoutLuma, sd->pipeLuma))
        return false;

    if (!createComputePipe(dd, optical_flow_spv, sizeof(optical_flow_spv),
                           {{0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {2, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr}},
                           32, sd->dsLayoutFlow, sd->plLayoutFlow, sd->pipeFlow))
        return false;

    if (!createComputePipe(dd, flow_smooth_spv, sizeof(flow_smooth_spv),
                           {{0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr}},
                           8, sd->dsLayoutSmooth, sd->plLayoutSmooth, sd->pipeSmooth))
        return false;

    if (!createComputePipe(dd, interpolate_warp_spv, sizeof(interpolate_warp_spv),
                           {{0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {2, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr},
                            {3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr}},
                           12, sd->dsLayoutInterp, sd->plLayoutInterp, sd->pipeInterp))
        return false;

    VkDescriptorPoolSize poolSizes[] = {
        {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 40},
        {VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 20},
    };
    VkDescriptorPoolCreateInfo dpci{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    dpci.maxSets = 15;
    dpci.poolSizeCount = 2;
    dpci.pPoolSizes = poolSizes;
    if (dd->CreateDescriptorPool(dd->device, &dpci, nullptr, &sd->descPool) != VK_SUCCESS)
        return false;

    VkDescriptorSetLayout layouts[15] = {
        sd->dsLayoutLuma, sd->dsLayoutLuma, sd->dsLayoutLuma,
        sd->dsLayoutLuma, sd->dsLayoutLuma, sd->dsLayoutLuma,
        sd->dsLayoutFlow, sd->dsLayoutFlow, sd->dsLayoutFlow,
        sd->dsLayoutFlow, sd->dsLayoutFlow, sd->dsLayoutFlow,
        sd->dsLayoutSmooth,
        sd->dsLayoutInterp, sd->dsLayoutInterp
    };
    VkDescriptorSet sets[15] = {};
    VkDescriptorSetAllocateInfo dsai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    dsai.descriptorPool = sd->descPool;
    dsai.descriptorSetCount = 15;
    dsai.pSetLayouts = layouts;
    if (dd->AllocateDescriptorSets(dd->device, &dsai, sets) != VK_SUCCESS)
        return false;
    sd->dsLuma[0][0] = sets[0]; sd->dsLuma[0][1] = sets[1];
    sd->dsLuma[1][0] = sets[2]; sd->dsLuma[1][1] = sets[3];
    sd->dsLuma[2][0] = sets[4]; sd->dsLuma[2][1] = sets[5];
    sd->dsFlow[0][0] = sets[6]; sd->dsFlow[0][1] = sets[7];
    sd->dsFlow[1][0] = sets[8]; sd->dsFlow[1][1] = sets[9];
    sd->dsFlow[2][0] = sets[10]; sd->dsFlow[2][1] = sets[11];
    sd->dsSmooth = sets[12];
    sd->dsInterp[0] = sets[13]; sd->dsInterp[1] = sets[14];

    auto imgInfo = [&](VkImageView v, VkImageLayout l, bool samp) {
        VkDescriptorImageInfo ii{};
        ii.sampler = samp ? sd->linearSampler : VK_NULL_HANDLE;
        ii.imageView = v;
        ii.imageLayout = l;
        return ii;
    };

    std::vector<VkWriteDescriptorSet> writes;
    VkDescriptorImageInfo infos[64];
    int idx = 0;
    auto pushSampler = [&](VkDescriptorSet s, uint32_t b, VkImageView v) {
        infos[idx] = imgInfo(v, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, true);
        VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        w.dstSet = s; w.dstBinding = b; w.descriptorCount = 1;
        w.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        w.pImageInfo = &infos[idx++];
        writes.push_back(w);
    };
    auto pushStorage = [&](VkDescriptorSet s, uint32_t b, VkImageView v) {
        infos[idx] = imgInfo(v, VK_IMAGE_LAYOUT_GENERAL, false);
        VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        w.dstSet = s; w.dstBinding = b; w.descriptorCount = 1;
        w.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
        w.pImageInfo = &infos[idx++];
        writes.push_back(w);
    };

    pushSampler(sd->dsSmooth, 0, sd->flowPyr[0].view);
    pushStorage(sd->dsSmooth, 1, sd->smoothFlowTex.view);

    for (int k = 0; k < 2; k++) {
        int prev = k ^ 1;
        pushSampler(sd->dsLuma[0][k], 0, sd->hist[k].view);
        pushStorage(sd->dsLuma[0][k], 1, sd->luma[0][k].view);
        pushSampler(sd->dsLuma[1][k], 0, sd->luma[0][k].view);
        pushStorage(sd->dsLuma[1][k], 1, sd->luma[1][k].view);
        pushSampler(sd->dsLuma[2][k], 0, sd->luma[1][k].view);
        pushStorage(sd->dsLuma[2][k], 1, sd->luma[2][k].view);

        // L2 (1/16): dummy coarse flow = smoothFlowTex (unused when hasCoarse=0)
        pushSampler(sd->dsFlow[2][k], 0, sd->luma[2][prev].view);
        pushSampler(sd->dsFlow[2][k], 1, sd->luma[2][k].view);
        pushSampler(sd->dsFlow[2][k], 2, sd->smoothFlowTex.view);
        pushStorage(sd->dsFlow[2][k], 3, sd->flowPyr[2].view);

        // L1 (1/8): coarse = flowPyr[2]
        pushSampler(sd->dsFlow[1][k], 0, sd->luma[1][prev].view);
        pushSampler(sd->dsFlow[1][k], 1, sd->luma[1][k].view);
        pushSampler(sd->dsFlow[1][k], 2, sd->flowPyr[2].view);
        pushStorage(sd->dsFlow[1][k], 3, sd->flowPyr[1].view);

        // L0 (1/4): coarse = flowPyr[1]
        pushSampler(sd->dsFlow[0][k], 0, sd->luma[0][prev].view);
        pushSampler(sd->dsFlow[0][k], 1, sd->luma[0][k].view);
        pushSampler(sd->dsFlow[0][k], 2, sd->flowPyr[1].view);
        pushStorage(sd->dsFlow[0][k], 3, sd->flowPyr[0].view);

        pushSampler(sd->dsInterp[k], 0, sd->hist[prev].view);
        pushSampler(sd->dsInterp[k], 1, sd->hist[k].view);
        pushSampler(sd->dsInterp[k], 2, sd->smoothFlowTex.view);
        pushStorage(sd->dsInterp[k], 3, sd->interpOut.view);
    }
    dd->UpdateDescriptorSets(dd->device, uint32_t(writes.size()), writes.data(), 0, nullptr);

    static constexpr int CMDS_PER_SLOT = 1 + FrameSlot::MAX_SUB;
    VkCommandBufferAllocateInfo cbai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    cbai.commandPool = sd->cmdPool;
    cbai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbai.commandBufferCount = SwapchainData::RING * CMDS_PER_SLOT;
    VkCommandBuffer cbs[SwapchainData::RING * CMDS_PER_SLOT] = {};
    if (dd->AllocateCommandBuffers(dd->device, &cbai, cbs) != VK_SUCCESS)
        return false;

    VkFenceCreateInfo fci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    fci.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    VkSemaphoreCreateInfo semci{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};

    sd->presentSemaphores.resize(sd->scImages.size(), VK_NULL_HANDLE);
    for (VkSemaphore& semaphore : sd->presentSemaphores) {
        if (dd->CreateSemaphore(dd->device, &semci, nullptr, &semaphore) != VK_SUCCESS) {
            return false;
        }
    }

    for (int i = 0; i < SwapchainData::RING; i++) {
        sd->slots[i].flowCmd = cbs[i * CMDS_PER_SLOT];
        if (dd->CreateFence(dd->device, &fci, nullptr, &sd->slots[i].fence) != VK_SUCCESS ||
            dd->CreateSemaphore(dd->device, &semci, nullptr, &sd->slots[i].flowDoneSem) != VK_SUCCESS) {
            return false;
        }
        for (int s = 0; s < FrameSlot::MAX_SUB; s++) {
            sd->slots[i].subCmd[s] = cbs[i * CMDS_PER_SLOT + 1 + s];
            if (dd->CreateFence(dd->device, &fci, nullptr, &sd->slots[i].subFence[s]) != VK_SUCCESS ||
                dd->CreateSemaphore(dd->device, &semci, nullptr, &sd->slots[i].subAcqSem[s]) != VK_SUCCESS ||
                dd->CreateSemaphore(dd->device, &semci, nullptr, &sd->slots[i].subChainSem[s]) != VK_SUCCESS) {
                return false;
            }
        }
    }

    sd->gpuReady = true;
    ALOGI("Initialized FG v3 GPU pipeline %ux%u (pyr L0=%ux%u L1=%ux%u L2=%ux%u, displayTiming=%d)",
          sd->width, sd->height, sd->pyrW[0], sd->pyrH[0], sd->pyrW[1], sd->pyrH[1],
          sd->pyrW[2], sd->pyrH[2], int(dd->hasDisplayTiming));
    return true;
}

static void addImgBarrier(std::vector<VkImageMemoryBarrier>& list, VkImage img,
                          VkImageLayout oldL, VkImageLayout newL,
                          VkAccessFlags srcA, VkAccessFlags dstA) {
    VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.oldLayout = oldL;
    b.newLayout = newL;
    b.srcAccessMask = srcA;
    b.dstAccessMask = dstA;
    b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = img;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    list.push_back(b);
}

static void blitFull(DeviceData* dd, VkCommandBuffer cmd, VkImage src, VkImageLayout srcL,
                     VkImage dst, VkImageLayout dstL, uint32_t w, uint32_t h) {
    VkImageBlit blit{};
    blit.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    blit.srcOffsets[1] = {int32_t(w), int32_t(h), 1};
    blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    blit.dstOffsets[1] = {int32_t(w), int32_t(h), 1};
    dd->CmdBlitImage(cmd, src, srcL, dst, dstL, 1, &blit, VK_FILTER_NEAREST);
}

static VkResult VKAPI_CALL FG_CreateSwapchainKHR(
    VkDevice device, const VkSwapchainCreateInfoKHR* pCreateInfo,
    const VkAllocationCallbacks* pAllocator, VkSwapchainKHR* pSwapchain) {
    DeviceData* dd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        dd = gDevices[dispatchKey(device)];
    }

    VkSwapchainCreateInfoKHR ci = *pCreateInfo;
    VkSurfaceCapabilitiesKHR caps{};
    if (dd->inst->GetPhysicalDeviceSurfaceCapabilitiesKHR &&
        dd->inst->GetPhysicalDeviceSurfaceCapabilitiesKHR(dd->physDev, ci.surface, &caps) == VK_SUCCESS) {
        if (caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
            ci.imageUsage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
        if (caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT)
            ci.imageUsage |= VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        uint32_t targetMin = std::max(ci.minImageCount, 5u);
        if (caps.maxImageCount > 0 && targetMin > caps.maxImageCount)
            targetMin = caps.maxImageCount;
        ci.minImageCount = std::max(ci.minImageCount, targetMin);
        ALOGI("CreateSwapchainKHR %ux%u fmt=%d minImg=%u->%u supportedUsage=0x%x",
              ci.imageExtent.width, ci.imageExtent.height, int(ci.imageFormat),
              pCreateInfo->minImageCount, ci.minImageCount, caps.supportedUsageFlags);
    } else {
        ci.imageUsage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        ci.minImageCount = std::max(ci.minImageCount, 5u);
    }

    VkResult res = dd->CreateSwapchainKHR(device, &ci, pAllocator, pSwapchain);
    if (res != VK_SUCCESS) return res;

    auto* sd = new SwapchainData();
    sd->swapchain = *pSwapchain;
    sd->device = device;
    sd->width = ci.imageExtent.width;
    sd->height = ci.imageExtent.height;
    sd->format = ci.imageFormat;

    uint32_t cnt = 0;
    if (dd->GetSwapchainImagesKHR(device, *pSwapchain, &cnt, nullptr) == VK_SUCCESS && cnt > 0) {
        sd->scImages.resize(cnt);
        dd->GetSwapchainImagesKHR(device, *pSwapchain, &cnt, sd->scImages.data());
    }

    std::lock_guard<std::mutex> lk(gLock);
    gSwapchains[*pSwapchain] = sd;
    return VK_SUCCESS;
}

static void VKAPI_CALL FG_DestroySwapchainKHR(
    VkDevice device, VkSwapchainKHR swapchain, const VkAllocationCallbacks* pAllocator) {
    DeviceData* dd = nullptr;
    SwapchainData* sd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        dd = gDevices[dispatchKey(device)];
        auto it = gSwapchains.find(swapchain);
        if (it != gSwapchains.end()) {
            sd = it->second;
            gSwapchains.erase(it);
        }
    }
    if (sd) {
        destroySwapchainGpu(dd, sd);
        delete sd;
    }
    dd->DestroySwapchainKHR(device, swapchain, pAllocator);
}

static VkResult VKAPI_CALL FG_QueuePresentKHR(VkQueue queue, const VkPresentInfoKHR* pPresentInfo) {
    DeviceData* dd = nullptr;
    SwapchainData* sd = nullptr;
    uint32_t qFam = 0;
    {
        std::lock_guard<std::mutex> lk(gLock);
        if (pPresentInfo && pPresentInfo->swapchainCount >= 1) {
            auto sit = gSwapchains.find(pPresentInfo->pSwapchains[0]);
            if (sit != gSwapchains.end()) sd = sit->second;
        }
        if (sd) {
            auto dit = gDevices.find(dispatchKey(sd->device));
            if (dit != gDevices.end()) dd = dit->second;
        }
        if (!dd) {
            auto dit = gDevices.find(dispatchKey(queue));
            if (dit != gDevices.end()) dd = dit->second;
        }
        if (dd) {
            auto qit = dd->queueFamilies.find(queue);
            qFam = (qit != dd->queueFamilies.end()) ? qit->second : dd->defaultComputeQueueFamily;
        }
    }

    if (!dd || !sd || !pPresentInfo || pPresentInfo->swapchainCount != 1 ||
        pPresentInfo->pImageIndices[0] >= sd->scImages.size()) {
        return dd->QueuePresentKHR(queue, pPresentInfo);
    }

    TfgControlSnapshot control = readControl();
    if (!sd->controlInitialized || sd->controlEnabled != control.enabled ||
        sd->controlTargetFps != control.targetFps) {
        sd->controlInitialized = true;
        sd->controlEnabled = control.enabled;
        sd->controlTargetFps = control.targetFps;
        sd->hasPrev = false;
        sd->prevPresentNs = 0;
        sd->nextGeneratedNs = 0;
        sd->nextOriginalNs = 0;
    }

    uint64_t outputIntervalNs = 1000000000ULL / uint64_t(control.targetFps);
    uint64_t originalIntervalNs = outputIntervalNs * (control.enabled ? 2 : 1);
    auto presentLimitedOriginal = [&]() {
        uint64_t deadline = sd->nextOriginalNs ? sd->nextOriginalNs : nowNs();
        sleepUntil(deadline);
        VkResult result = dd->QueuePresentKHR(queue, pPresentInfo);
        if (result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR) recordAccepted(false);
        uint64_t now = nowNs();
        uint64_t base = deadline;
        if (now > deadline + 2 * originalIntervalNs) base = now;
        sd->nextOriginalNs = base + originalIntervalNs;
        sd->prevPresentNs = now;
        return result;
    };

    if (!control.enabled) {
        return presentLimitedOriginal();
    }

    if (sd->gpuFailed) {
        return presentLimitedOriginal();
    }

    if (!sd->gpuReady) {
        if (!initSwapchainGpu(dd, sd, qFam)) {
            ALOGE("Failed to init FG GPU pipeline; disabling FG for swapchain");
            destroySwapchainGpu(dd, sd);
            sd->gpuFailed = true;
            return presentLimitedOriginal();
        }
    }

    uint64_t tNow = nowNs();
    double dtMs = (sd->prevPresentNs > 0) ? double(tNow - sd->prevPresentNs) / 1e6 : 33.33;
    sd->prevPresentNs = tNow;
    sd->frameCounter++;

    constexpr int mult = 2;
    bool wantGen = sd->hasPrev;
    originalIntervalNs = outputIntervalNs * mult;

    FrameSlot& slot = sd->slots[sd->ringIdx];
    VkFence waitFences[1 + FrameSlot::MAX_SUB] = {
        slot.fence, slot.subFence[0], slot.subFence[1], slot.subFence[2]};
    dd->WaitForFences(dd->device, 1 + FrameSlot::MAX_SUB, waitFences, VK_TRUE, UINT64_MAX);
    dd->ResetFences(dd->device, 1, &slot.fence);
    dd->ResetCommandBuffer(slot.flowCmd, 0);

    VkCommandBufferBeginInfo cbbi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    cbbi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    dd->BeginCommandBuffer(slot.flowCmd, &cbbi);

    VkImage currImg = sd->scImages[pPresentInfo->pImageIndices[0]];
    int cSlot = sd->currSlot;
    VkCommandBuffer cmd = slot.flowCmd;

    VkImageMemoryBarrier barBuf[8];
    uint32_t barCnt = 0;
    auto pushBar = [&](VkImage img, VkImageLayout oldL, VkImageLayout newL,
                       VkAccessFlags srcA, VkAccessFlags dstA) {
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.oldLayout = oldL; b.newLayout = newL;
        b.srcAccessMask = srcA; b.dstAccessMask = dstA;
        b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.image = img;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        barBuf[barCnt++] = b;
    };
    auto flushBar = [&](VkPipelineStageFlags srcSt, VkPipelineStageFlags dstSt) {
        dd->CmdPipelineBarrier(cmd, srcSt, dstSt, 0, 0, nullptr, 0, nullptr, barCnt, barBuf);
        barCnt = 0;
    };

    pushBar(currImg, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
            0, VK_ACCESS_TRANSFER_READ_BIT);
    pushBar(sd->hist[cSlot].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
            0, VK_ACCESS_TRANSFER_WRITE_BIT);
    flushBar(VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

    blitFull(dd, cmd, currImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
             sd->hist[cSlot].image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, sd->width, sd->height);

    pushBar(currImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
            VK_ACCESS_TRANSFER_READ_BIT, 0);
    pushBar(sd->hist[cSlot].image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
            VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
    pushBar(sd->luma[0][cSlot].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
            0, VK_ACCESS_SHADER_WRITE_BIT);
    flushBar(VK_PIPELINE_STAGE_TRANSFER_BIT,
             VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);

    // 1. Build 3-level Luma Pyramid: L0 (1/4) -> L1 (1/8) -> L2 (1/16)
    dd->CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->pipeLuma);
    auto dispatchLuma = [&](int lvl, int32_t sw, int32_t sh, int32_t isRgb) {
        struct { int32_t sw, sh, dw, dh, isRgb; } pc{
            sw, sh, int32_t(sd->pyrW[lvl]), int32_t(sd->pyrH[lvl]), isRgb};
        dd->CmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->plLayoutLuma,
                                  0, 1, &sd->dsLuma[lvl][cSlot], 0, nullptr);
        dd->CmdPushConstants(cmd, sd->plLayoutLuma, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pc), &pc);
        dd->CmdDispatch(cmd, (sd->pyrW[lvl] + 15) / 16, (sd->pyrH[lvl] + 15) / 16, 1);
    };

    dispatchLuma(0, int32_t(sd->width), int32_t(sd->height), 1);
    pushBar(sd->luma[0][cSlot].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
            VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
    pushBar(sd->luma[1][cSlot].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
            0, VK_ACCESS_SHADER_WRITE_BIT);
    flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    dispatchLuma(1, int32_t(sd->pyrW[0]), int32_t(sd->pyrH[0]), 0);
    pushBar(sd->luma[1][cSlot].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
            VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
    pushBar(sd->luma[2][cSlot].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
            0, VK_ACCESS_SHADER_WRITE_BIT);
    flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    dispatchLuma(2, int32_t(sd->pyrW[1]), int32_t(sd->pyrH[1]), 0);
    pushBar(sd->luma[2][cSlot].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
            VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);

    if (wantGen) {
        // 2. Hierarchical Coarse-to-Fine Optical Flow: L2 (1/16) -> L1 (1/8) -> L0 (1/4)
        pushBar(sd->flowPyr[2].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                0, VK_ACCESS_SHADER_WRITE_BIT);
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

        dd->CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->pipeFlow);
        auto dispatchFlow = [&](int lvl, int32_t rad, int32_t hasCoarse, int32_t subpx, float scale) {
            struct { int32_t lw, lh, fw, fh, rad, hasCoarse, subpx; float scale; } pc{
                int32_t(sd->pyrW[lvl]), int32_t(sd->pyrH[lvl]),
                int32_t(sd->pyrW[lvl]), int32_t(sd->pyrH[lvl]),
                rad, hasCoarse, subpx, scale};
            dd->CmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->plLayoutFlow,
                                      0, 1, &sd->dsFlow[lvl][cSlot], 0, nullptr);
            dd->CmdPushConstants(cmd, sd->plLayoutFlow, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pc), &pc);
            dd->CmdDispatch(cmd, (sd->pyrW[lvl] + 15) / 16, (sd->pyrH[lvl] + 15) / 16, 1);
        };

        dispatchFlow(2, 6, 0, 0, 16.0f);
        pushBar(sd->flowPyr[2].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
        pushBar(sd->flowPyr[1].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                0, VK_ACCESS_SHADER_WRITE_BIT);
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

        dispatchFlow(1, 2, 1, 0, 8.0f);
        pushBar(sd->flowPyr[1].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
        pushBar(sd->flowPyr[0].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                0, VK_ACCESS_SHADER_WRITE_BIT);
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

        dispatchFlow(0, 1, 1, 1, 4.0f);
        pushBar(sd->flowPyr[0].image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
        pushBar(sd->smoothFlowTex.image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                0, VK_ACCESS_SHADER_WRITE_BIT);
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

        // 3. Spatial Bilateral Flow Denoising -> leave smoothFlowTex ready for sub-frame warps
        struct { int32_t fw, fh; } pcSmooth{int32_t(sd->pyrW[0]), int32_t(sd->pyrH[0])};
        dd->CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->pipeSmooth);
        dd->CmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->plLayoutSmooth,
                                  0, 1, &sd->dsSmooth, 0, nullptr);
        dd->CmdPushConstants(cmd, sd->plLayoutSmooth, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pcSmooth), &pcSmooth);
        dd->CmdDispatch(cmd, (sd->pyrW[0] + 15) / 16, (sd->pyrH[0] + 15) / 16, 1);

        pushBar(sd->smoothFlowTex.image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    } else {
        flushBar(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    }

    dd->EndCommandBuffer(cmd);

    static constexpr uint32_t MAX_WAIT_SEMS = 16;
    VkSemaphore waitSems[MAX_WAIT_SEMS];
    VkPipelineStageFlags waitStages[MAX_WAIT_SEMS];
    uint32_t waitCnt = std::min(pPresentInfo->waitSemaphoreCount, MAX_WAIT_SEMS);
    for (uint32_t i = 0; i < waitCnt; i++) {
        waitSems[i] = pPresentInfo->pWaitSemaphores[i];
        waitStages[i] = VK_PIPELINE_STAGE_TRANSFER_BIT;
    }

    VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si.waitSemaphoreCount = waitCnt;
    si.pWaitSemaphores = waitCnt ? waitSems : nullptr;
    si.pWaitDstStageMask = waitCnt ? waitStages : nullptr;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmd;
    si.signalSemaphoreCount = 1;
    VkSemaphore realPresentSem = sd->presentSemaphores[pPresentInfo->pImageIndices[0]];
    si.pSignalSemaphores = wantGen ? &slot.flowDoneSem : &realPresentSem;

    VkResult sr = dd->QueueSubmit(queue, 1, &si, wantGen ? VK_NULL_HANDLE : slot.fence);
    if (sr != VK_SUCCESS) {
        ALOGE("TFG flow QueueSubmit failed: %d", int(sr));
        return sr;
    }

    if (wantGen) {
        VkSemaphore chainSem = slot.flowDoneSem;
        int genCount = mult - 1;
        for (int sub = 0; sub < genCount; sub++) {
            uint32_t fgIdx = 0;
            VkResult ar = dd->AcquireNextImageKHR(
                dd->device, sd->swapchain, 20000000ULL, slot.subAcqSem[sub], VK_NULL_HANDLE, &fgIdx);
            if ((ar != VK_SUCCESS && ar != VK_SUBOPTIMAL_KHR) || fgIdx >= sd->scImages.size() ||
                fgIdx == pPresentInfo->pImageIndices[0]) {
                break;
            }

            dd->ResetFences(dd->device, 1, &slot.subFence[sub]);
            VkCommandBuffer scmd = slot.subCmd[sub];
            dd->ResetCommandBuffer(scmd, 0);
            dd->BeginCommandBuffer(scmd, &cbbi);

            auto makeBar = [](VkImage img, VkImageLayout oldL, VkImageLayout newL,
                              VkAccessFlags srcA, VkAccessFlags dstA) {
                VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
                b.oldLayout = oldL; b.newLayout = newL;
                b.srcAccessMask = srcA; b.dstAccessMask = dstA;
                b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                b.image = img;
                b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
                return b;
            };

            VkImageMemoryBarrier b0 = makeBar(sd->interpOut.image, VK_IMAGE_LAYOUT_UNDEFINED,
                                              VK_IMAGE_LAYOUT_GENERAL, 0, VK_ACCESS_SHADER_WRITE_BIT);
            dd->CmdPipelineBarrier(scmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                                   0, 0, nullptr, 0, nullptr, 1, &b0);

            float alpha = float(sub + 1) / float(mult);
            struct { int32_t w, h; float alpha; } pcInterp{int32_t(sd->width), int32_t(sd->height), alpha};
            dd->CmdBindPipeline(scmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->pipeInterp);
            dd->CmdBindDescriptorSets(scmd, VK_PIPELINE_BIND_POINT_COMPUTE, sd->plLayoutInterp,
                                      0, 1, &sd->dsInterp[cSlot], 0, nullptr);
            dd->CmdPushConstants(scmd, sd->plLayoutInterp, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pcInterp), &pcInterp);
            dd->CmdDispatch(scmd, (sd->width + 15) / 16, (sd->height + 15) / 16, 1);

            VkImage fgImg = sd->scImages[fgIdx];
            VkImageMemoryBarrier b1[2] = {
                makeBar(sd->interpOut.image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT),
                makeBar(fgImg, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        0, VK_ACCESS_TRANSFER_WRITE_BIT),
            };
            dd->CmdPipelineBarrier(scmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                                   0, 0, nullptr, 0, nullptr, 2, b1);

            blitFull(dd, scmd, sd->interpOut.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                     fgImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, sd->width, sd->height);

            VkImageMemoryBarrier b2 = makeBar(fgImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                                              VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0);
            dd->CmdPipelineBarrier(scmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                                   0, 0, nullptr, 0, nullptr, 1, &b2);
            dd->EndCommandBuffer(scmd);

            VkSemaphore subWaits[2] = {chainSem, slot.subAcqSem[sub]};
            VkPipelineStageFlags subStages[2] = {VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT};
            VkSemaphore subSigs[2] = {sd->presentSemaphores[fgIdx], slot.subChainSem[sub]};

            VkSubmitInfo subSi{VK_STRUCTURE_TYPE_SUBMIT_INFO};
            subSi.waitSemaphoreCount = 2;
            subSi.pWaitSemaphores = subWaits;
            subSi.pWaitDstStageMask = subStages;
            subSi.commandBufferCount = 1;
            subSi.pCommandBuffers = &scmd;
            subSi.signalSemaphoreCount = 2;
            subSi.pSignalSemaphores = subSigs;

            if (dd->QueueSubmit(queue, 1, &subSi, slot.subFence[sub]) != VK_SUCCESS) {
                break;
            }

            VkPresentInfoKHR fgPI{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
            fgPI.waitSemaphoreCount = 1;
            fgPI.pWaitSemaphores = &sd->presentSemaphores[fgIdx];
            fgPI.swapchainCount = 1;
            fgPI.pSwapchains = &sd->swapchain;
            fgPI.pImageIndices = &fgIdx;
            sleepUntil(sd->nextGeneratedNs);
            VkResult fgRes = dd->QueuePresentKHR(queue, &fgPI);
            if (fgRes != VK_SUCCESS && fgRes != VK_SUBOPTIMAL_KHR) {
                break;
            }
            sd->fgGenerated++;
            recordAccepted(true);
            chainSem = slot.subChainSem[sub];
        }

        VkPipelineStageFlags stageMask = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
        VkSubmitInfo si2{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        si2.waitSemaphoreCount = 1;
        si2.pWaitSemaphores = &chainSem;
        si2.pWaitDstStageMask = &stageMask;
        si2.signalSemaphoreCount = 1;
        si2.pSignalSemaphores = &realPresentSem;
        VkResult sr2 = dd->QueueSubmit(queue, 1, &si2, slot.fence);
        if (sr2 != VK_SUCCESS) {
            ALOGE("TFG real QueueSubmit2 failed: %d", int(sr2));
            return sr2;
        }
    }

    VkPresentInfoKHR realPI = *pPresentInfo;
    realPI.waitSemaphoreCount = 1;
    realPI.pWaitSemaphores = &realPresentSem;
    uint64_t originalDeadline = sd->nextOriginalNs ? sd->nextOriginalNs : tNow;
    sleepUntil(originalDeadline);
    VkResult finalRes = dd->QueuePresentKHR(queue, &realPI);
    uint64_t scheduleBase = originalDeadline;
    if (tNow > originalDeadline + 2 * originalIntervalNs) {
        scheduleBase = tNow;
    }
    sd->nextGeneratedNs = scheduleBase + outputIntervalNs;
    sd->nextOriginalNs = scheduleBase + originalIntervalNs;

    bool originalAccepted = finalRes == VK_SUCCESS || finalRes == VK_SUBOPTIMAL_KHR;
    if (originalAccepted) recordAccepted(false);

    if ((sd->frameCounter % 120) == 0) {
        ALOGI("TFG pacing: originals=%llu generated=%llu input_dt=%.1fms multiplier=%dx",
              (unsigned long long)sd->frameCounter,
              (unsigned long long)sd->fgGenerated, dtMs, mult);
    }

    sd->hasPrev = true;
    sd->currSlot ^= 1;
    sd->ringIdx = (sd->ringIdx + 1) % SwapchainData::RING;
    return finalRes;
}

static void VKAPI_CALL FG_GetDeviceQueue(VkDevice device, uint32_t queueFamilyIndex,
                                         uint32_t queueIndex, VkQueue* pQueue) {
    DeviceData* dd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        dd = gDevices[dispatchKey(device)];
    }
    dd->GetDeviceQueue(device, queueFamilyIndex, queueIndex, pQueue);
    if (pQueue && *pQueue) {
        std::lock_guard<std::mutex> lk(gLock);
        dd->queueFamilies[*pQueue] = queueFamilyIndex;
    }
}

static void VKAPI_CALL FG_GetDeviceQueue2(VkDevice device, const VkDeviceQueueInfo2* pQueueInfo, VkQueue* pQueue) {
    DeviceData* dd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        dd = gDevices[dispatchKey(device)];
    }
    dd->GetDeviceQueue2(device, pQueueInfo, pQueue);
    if (pQueue && *pQueue && pQueueInfo) {
        std::lock_guard<std::mutex> lk(gLock);
        dd->queueFamilies[*pQueue] = pQueueInfo->queueFamilyIndex;
    }
}

static VkLayerInstanceCreateInfo* findInstChain(const VkInstanceCreateInfo* ci) {
    auto* cur = reinterpret_cast<const VkLayerInstanceCreateInfo*>(ci->pNext);
    while (cur) {
        if (cur->sType == VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO && cur->function == VK_LAYER_LINK_INFO)
            return const_cast<VkLayerInstanceCreateInfo*>(cur);
        cur = reinterpret_cast<const VkLayerInstanceCreateInfo*>(cur->pNext);
    }
    return nullptr;
}

static VkLayerDeviceCreateInfo* findDevChain(const VkDeviceCreateInfo* ci) {
    auto* cur = reinterpret_cast<const VkLayerDeviceCreateInfo*>(ci->pNext);
    while (cur) {
        if (cur->sType == VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO && cur->function == VK_LAYER_LINK_INFO)
            return const_cast<VkLayerDeviceCreateInfo*>(cur);
        cur = reinterpret_cast<const VkLayerDeviceCreateInfo*>(cur->pNext);
    }
    return nullptr;
}

extern "C" {

VK_LAYER_EXPORT PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance instance, const char* pName);
VK_LAYER_EXPORT PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice device, const char* pName);

static VkResult VKAPI_CALL FG_CreateInstance(
    const VkInstanceCreateInfo* pCreateInfo, const VkAllocationCallbacks* pAllocator, VkInstance* pInstance) {
    VkLayerInstanceCreateInfo* chain = findInstChain(pCreateInfo);
    if (!chain || !chain->u.pLayerInfo) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetInstanceProcAddr nextGIPA = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;

    auto nextCreate = reinterpret_cast<PFN_vkCreateInstance>(nextGIPA(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!nextCreate) return VK_ERROR_INITIALIZATION_FAILED;
    VkResult res = nextCreate(pCreateInfo, pAllocator, pInstance);
    if (res != VK_SUCCESS) return res;

    auto* id = new InstanceData();
    id->instance = *pInstance;
    id->nextGetInstanceProcAddr = nextGIPA;
#define LOAD_I(fn) id->fn = reinterpret_cast<PFN_vk##fn>(nextGIPA(*pInstance, "vk" #fn))
    LOAD_I(DestroyInstance);
    LOAD_I(EnumeratePhysicalDevices);
    LOAD_I(GetPhysicalDeviceMemoryProperties);
    LOAD_I(GetPhysicalDeviceQueueFamilyProperties);
    LOAD_I(GetPhysicalDeviceSurfaceCapabilitiesKHR);
    LOAD_I(EnumerateDeviceExtensionProperties);
#undef LOAD_I

    std::lock_guard<std::mutex> lk(gLock);
    gInstances[dispatchKey(*pInstance)] = id;
    if (id->EnumeratePhysicalDevices) {
        uint32_t n = 0;
        if (id->EnumeratePhysicalDevices(*pInstance, &n, nullptr) == VK_SUCCESS && n > 0) {
            std::vector<VkPhysicalDevice> pds(n);
            id->EnumeratePhysicalDevices(*pInstance, &n, pds.data());
            for (auto pd : pds) gPhysDevs[dispatchKey(pd)] = id;
        }
    }
    ALOGI("VK_LAYER_TFG_framegen CreateInstance ok");
    return VK_SUCCESS;
}

static void VKAPI_CALL FG_DestroyInstance(VkInstance instance, const VkAllocationCallbacks* pAllocator) {
    InstanceData* id = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        auto it = gInstances.find(dispatchKey(instance));
        if (it != gInstances.end()) {
            id = it->second;
            gInstances.erase(it);
        }
    }
    if (id) {
        if (id->DestroyInstance) id->DestroyInstance(instance, pAllocator);
        delete id;
    }
}

static VkResult VKAPI_CALL FG_EnumeratePhysicalDevices(
    VkInstance instance, uint32_t* pPhysicalDeviceCount, VkPhysicalDevice* pPhysicalDevices) {
    InstanceData* id = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        id = gInstances[dispatchKey(instance)];
    }
    VkResult r = id->EnumeratePhysicalDevices(instance, pPhysicalDeviceCount, pPhysicalDevices);
    if (r == VK_SUCCESS && pPhysicalDevices) {
        std::lock_guard<std::mutex> lk(gLock);
        for (uint32_t i = 0; i < *pPhysicalDeviceCount; i++)
            gPhysDevs[dispatchKey(pPhysicalDevices[i])] = id;
    }
    return r;
}

static VkResult VKAPI_CALL FG_CreateDevice(
    VkPhysicalDevice physicalDevice, const VkDeviceCreateInfo* pCreateInfo,
    const VkAllocationCallbacks* pAllocator, VkDevice* pDevice) {
    VkLayerDeviceCreateInfo* chain = findDevChain(pCreateInfo);
    if (!chain || !chain->u.pLayerInfo) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetInstanceProcAddr nextGIPA = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr nextGDPA = chain->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;

    auto nextCreate = reinterpret_cast<PFN_vkCreateDevice>(nextGIPA(VK_NULL_HANDLE, "vkCreateDevice"));
    if (!nextCreate) return VK_ERROR_INITIALIZATION_FAILED;

    InstanceData* id = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        id = gPhysDevs[dispatchKey(physicalDevice)];
    }

    bool dtSupported = false;
    bool dtAlreadyReq = false;
    for (uint32_t i = 0; i < pCreateInfo->enabledExtensionCount; i++) {
        if (!strcmp(pCreateInfo->ppEnabledExtensionNames[i], VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME)) {
            dtAlreadyReq = true;
            dtSupported = true;
        }
    }
    if (!dtAlreadyReq && id && id->EnumerateDeviceExtensionProperties) {
        uint32_t cnt = 0;
        if (id->EnumerateDeviceExtensionProperties(physicalDevice, nullptr, &cnt, nullptr) == VK_SUCCESS && cnt > 0) {
            std::vector<VkExtensionProperties> exts(cnt);
            id->EnumerateDeviceExtensionProperties(physicalDevice, nullptr, &cnt, exts.data());
            for (const auto& e : exts) {
                if (!strcmp(e.extensionName, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME)) {
                    dtSupported = true;
                    break;
                }
            }
        }
    }

    VkResult res = VK_ERROR_INITIALIZATION_FAILED;
    bool dtActive = dtAlreadyReq;
    if (dtSupported && !dtAlreadyReq) {
        std::vector<const char*> reqExts(
            pCreateInfo->ppEnabledExtensionNames,
            pCreateInfo->ppEnabledExtensionNames + pCreateInfo->enabledExtensionCount);
        reqExts.push_back(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
        VkDeviceCreateInfo modCi = *pCreateInfo;
        modCi.enabledExtensionCount = uint32_t(reqExts.size());
        modCi.ppEnabledExtensionNames = reqExts.data();
        res = nextCreate(physicalDevice, &modCi, pAllocator, pDevice);
        if (res == VK_SUCCESS) {
            dtActive = true;
        } else {
            res = nextCreate(physicalDevice, pCreateInfo, pAllocator, pDevice);
        }
    } else {
        res = nextCreate(physicalDevice, pCreateInfo, pAllocator, pDevice);
    }
    if (res != VK_SUCCESS) return res;

    auto* dd = new DeviceData();
    dd->device = *pDevice;
    dd->physDev = physicalDevice;
    dd->inst = id;
    dd->hasDisplayTiming = dtActive;
    dd->nextGetDeviceProcAddr = nextGDPA;
    if (pCreateInfo->queueCreateInfoCount > 0)
        dd->defaultComputeQueueFamily = pCreateInfo->pQueueCreateInfos[0].queueFamilyIndex;

#define LOAD_D(fn) dd->fn = reinterpret_cast<PFN_vk##fn>(nextGDPA(*pDevice, "vk" #fn))
    LOAD_D(DestroyDevice);
    LOAD_D(GetDeviceQueue);
    LOAD_D(GetDeviceQueue2);
    LOAD_D(CreateSwapchainKHR);
    LOAD_D(DestroySwapchainKHR);
    LOAD_D(GetSwapchainImagesKHR);
    LOAD_D(AcquireNextImageKHR);
    LOAD_D(QueuePresentKHR);
    LOAD_D(QueueSubmit);
    LOAD_D(DeviceWaitIdle);
    LOAD_D(CreateCommandPool);
    LOAD_D(DestroyCommandPool);
    LOAD_D(AllocateCommandBuffers);
    LOAD_D(BeginCommandBuffer);
    LOAD_D(EndCommandBuffer);
    LOAD_D(ResetCommandBuffer);
    LOAD_D(CreateFence);
    LOAD_D(DestroyFence);
    LOAD_D(WaitForFences);
    LOAD_D(ResetFences);
    LOAD_D(CreateSemaphore);
    LOAD_D(DestroySemaphore);
    LOAD_D(CreateImage);
    LOAD_D(DestroyImage);
    LOAD_D(GetImageMemoryRequirements);
    LOAD_D(AllocateMemory);
    LOAD_D(FreeMemory);
    LOAD_D(BindImageMemory);
    LOAD_D(CreateImageView);
    LOAD_D(DestroyImageView);
    LOAD_D(CreateSampler);
    LOAD_D(DestroySampler);
    LOAD_D(CreateShaderModule);
    LOAD_D(DestroyShaderModule);
    LOAD_D(CreateDescriptorSetLayout);
    LOAD_D(DestroyDescriptorSetLayout);
    LOAD_D(CreateDescriptorPool);
    LOAD_D(DestroyDescriptorPool);
    LOAD_D(AllocateDescriptorSets);
    LOAD_D(UpdateDescriptorSets);
    LOAD_D(CreatePipelineLayout);
    LOAD_D(DestroyPipelineLayout);
    LOAD_D(CreateComputePipelines);
    LOAD_D(DestroyPipeline);
    LOAD_D(CmdPipelineBarrier);
    LOAD_D(CmdBlitImage);
    LOAD_D(CmdBindPipeline);
    LOAD_D(CmdBindDescriptorSets);
    LOAD_D(CmdPushConstants);
    LOAD_D(CmdDispatch);
#undef LOAD_D

    std::lock_guard<std::mutex> lk(gLock);
    gDevices[dispatchKey(*pDevice)] = dd;
    ALOGI("VK_LAYER_TFG_framegen CreateDevice ok");
    return VK_SUCCESS;
}

static void VKAPI_CALL FG_DestroyDevice(VkDevice device, const VkAllocationCallbacks* pAllocator) {
    DeviceData* dd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        auto it = gDevices.find(dispatchKey(device));
        if (it != gDevices.end()) {
            dd = it->second;
            gDevices.erase(it);
        }
    }
    if (dd) {
        if (dd->DestroyDevice) dd->DestroyDevice(device, pAllocator);
        delete dd;
    }
}

VK_LAYER_EXPORT VkResult VKAPI_CALL vkEnumerateInstanceLayerProperties(
    uint32_t* pPropertyCount, VkLayerProperties* pProperties) {
    if (!pProperties) {
        *pPropertyCount = 1;
        return VK_SUCCESS;
    }
    if (*pPropertyCount < 1) return VK_INCOMPLETE;
    *pPropertyCount = 1;
    memset(pProperties, 0, sizeof(VkLayerProperties));
    strncpy(pProperties->layerName, LAYER_NAME, VK_MAX_EXTENSION_NAME_SIZE - 1);
    strncpy(pProperties->description, LAYER_DESC, VK_MAX_DESCRIPTION_SIZE - 1);
    pProperties->specVersion = VK_API_VERSION_1_3;
    pProperties->implementationVersion = 1;
    return VK_SUCCESS;
}

VK_LAYER_EXPORT VkResult VKAPI_CALL vkEnumerateDeviceLayerProperties(
    VkPhysicalDevice, uint32_t* pPropertyCount, VkLayerProperties* pProperties) {
    return vkEnumerateInstanceLayerProperties(pPropertyCount, pProperties);
}

VK_LAYER_EXPORT VkResult VKAPI_CALL vkEnumerateInstanceExtensionProperties(
    const char* pLayerName, uint32_t* pPropertyCount, VkExtensionProperties*) {
    if (pLayerName && !strcmp(pLayerName, LAYER_NAME)) {
        *pPropertyCount = 0;
        return VK_SUCCESS;
    }
    return VK_ERROR_LAYER_NOT_PRESENT;
}

VK_LAYER_EXPORT VkResult VKAPI_CALL vkEnumerateDeviceExtensionProperties(
    VkPhysicalDevice physicalDevice, const char* pLayerName,
    uint32_t* pPropertyCount, VkExtensionProperties* pProperties) {
    if (pLayerName && !strcmp(pLayerName, LAYER_NAME)) {
        *pPropertyCount = 0;
        return VK_SUCCESS;
    }
    InstanceData* id = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        auto it = gPhysDevs.find(dispatchKey(physicalDevice));
        if (it != gPhysDevs.end()) id = it->second;
    }
    if (id && id->EnumerateDeviceExtensionProperties)
        return id->EnumerateDeviceExtensionProperties(physicalDevice, pLayerName, pPropertyCount, pProperties);
    return VK_ERROR_LAYER_NOT_PRESENT;
}

VK_LAYER_EXPORT PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice device, const char* pName) {
    if (!pName) return nullptr;
    if (!strcmp(pName, "vkGetDeviceProcAddr")) return reinterpret_cast<PFN_vkVoidFunction>(vkGetDeviceProcAddr);
    if (!strcmp(pName, "vkDestroyDevice")) return reinterpret_cast<PFN_vkVoidFunction>(FG_DestroyDevice);
    if (!strcmp(pName, "vkGetDeviceQueue")) return reinterpret_cast<PFN_vkVoidFunction>(FG_GetDeviceQueue);
    if (!strcmp(pName, "vkGetDeviceQueue2")) return reinterpret_cast<PFN_vkVoidFunction>(FG_GetDeviceQueue2);
    if (!strcmp(pName, "vkCreateSwapchainKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_CreateSwapchainKHR);
    if (!strcmp(pName, "vkDestroySwapchainKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_DestroySwapchainKHR);
    if (!strcmp(pName, "vkQueuePresentKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_QueuePresentKHR);

    DeviceData* dd = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        auto it = gDevices.find(dispatchKey(device));
        if (it != gDevices.end()) dd = it->second;
    }
    return (dd && dd->nextGetDeviceProcAddr) ? dd->nextGetDeviceProcAddr(device, pName) : nullptr;
}

VK_LAYER_EXPORT PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance instance, const char* pName) {
    if (!pName) return nullptr;
    if (!strcmp(pName, "vkGetInstanceProcAddr")) return reinterpret_cast<PFN_vkVoidFunction>(vkGetInstanceProcAddr);
    if (!strcmp(pName, "vkCreateInstance")) return reinterpret_cast<PFN_vkVoidFunction>(FG_CreateInstance);
    if (!strcmp(pName, "vkDestroyInstance")) return reinterpret_cast<PFN_vkVoidFunction>(FG_DestroyInstance);
    if (!strcmp(pName, "vkEnumeratePhysicalDevices")) return reinterpret_cast<PFN_vkVoidFunction>(FG_EnumeratePhysicalDevices);
    if (!strcmp(pName, "vkCreateDevice")) return reinterpret_cast<PFN_vkVoidFunction>(FG_CreateDevice);
    if (!strcmp(pName, "vkEnumerateInstanceLayerProperties")) return reinterpret_cast<PFN_vkVoidFunction>(vkEnumerateInstanceLayerProperties);
    if (!strcmp(pName, "vkEnumerateDeviceLayerProperties")) return reinterpret_cast<PFN_vkVoidFunction>(vkEnumerateDeviceLayerProperties);
    if (!strcmp(pName, "vkEnumerateInstanceExtensionProperties")) return reinterpret_cast<PFN_vkVoidFunction>(vkEnumerateInstanceExtensionProperties);
    if (!strcmp(pName, "vkEnumerateDeviceExtensionProperties")) return reinterpret_cast<PFN_vkVoidFunction>(vkEnumerateDeviceExtensionProperties);
    if (!strcmp(pName, "vkGetDeviceProcAddr")) return reinterpret_cast<PFN_vkVoidFunction>(vkGetDeviceProcAddr);
    if (!strcmp(pName, "vkDestroyDevice")) return reinterpret_cast<PFN_vkVoidFunction>(FG_DestroyDevice);
    if (!strcmp(pName, "vkGetDeviceQueue")) return reinterpret_cast<PFN_vkVoidFunction>(FG_GetDeviceQueue);
    if (!strcmp(pName, "vkGetDeviceQueue2")) return reinterpret_cast<PFN_vkVoidFunction>(FG_GetDeviceQueue2);
    if (!strcmp(pName, "vkCreateSwapchainKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_CreateSwapchainKHR);
    if (!strcmp(pName, "vkDestroySwapchainKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_DestroySwapchainKHR);
    if (!strcmp(pName, "vkQueuePresentKHR")) return reinterpret_cast<PFN_vkVoidFunction>(FG_QueuePresentKHR);

    InstanceData* id = nullptr;
    {
        std::lock_guard<std::mutex> lk(gLock);
        auto it = gInstances.find(dispatchKey(instance));
        if (it != gInstances.end()) id = it->second;
    }
    return (id && id->nextGetInstanceProcAddr) ? id->nextGetInstanceProcAddr(instance, pName) : nullptr;
}

} // extern "C"
